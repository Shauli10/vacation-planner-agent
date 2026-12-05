/*
 * Copyright 2024-2026 Embabel Pty Ltd.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.shauli.vacationplanner.provider.search;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

import com.fasterxml.jackson.databind.JsonNode;
import com.shauli.vacationplanner.VacationPlannerProperties;
import com.shauli.vacationplanner.model.VacationPlanModels;
import com.shauli.vacationplanner.provider.VacationProviders;
import com.shauli.vacationplanner.provider.search.DestinationLocation.Coordinates;
import com.shauli.vacationplanner.support.ReviewQuality;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "embabel.vacation.providers.mode", havingValue = "hybrid")
public class SerpApiHotelsProvider implements VacationProviders.HotelsProvider {
	private final SerpApiSearchClient client;
	private final VacationPlannerProperties properties;

	public SerpApiHotelsProvider(SerpApiSearchClient client, VacationPlannerProperties properties) {
		this.client = client;
		this.properties = properties;
	}

	@Override
	public List<VacationPlanModels.HotelOption> findHotels(VacationPlanModels.TripRequest request,
			VacationPlanModels.DestinationOption destination, int maxOptions) {
		return searchHotels(request, destination, maxOptions).items();
	}

	@Override
	public VacationPlanModels.HotelOptions searchHotels(VacationPlanModels.TripRequest request,
			VacationPlanModels.DestinationOption destination, int maxOptions) {
		var guests = TravelGuests.from(request, true);
		if (request.startDate() == null || request.endDate() == null
				|| !request.endDate().isAfter(request.startDate())) {
			throw new TravelSearchException("Specify checkout after check-in.");
		}
		var params = new LinkedHashMap<String, String>();
		params.put("engine", "google_hotels");
		params.put("q", destination.name());
		params.put("check_in_date", request.startDate().toString());
		params.put("check_out_date", request.endDate().toString());
		params.put("adults", Integer.toString(guests.adults()));
		params.put("children", Integer.toString(guests.children()));
		if (!guests.ages().isEmpty()) {
			params.put("children_ages", guests.ages().stream().map(age -> Integer.toString(Math.max(1, age)))
					.collect(Collectors.joining(",")));
		}
		params.put("currency", request.currency());
		var options = new ArrayList<VacationPlanModels.HotelOption>();
		var warnings = new ArrayList<String>();
		warnings.add(
				"Google Hotels prices and availability may change; SerpApi may return results cached up to one hour. Verify occupancy, taxes, fees and booking details. A zero nightly rate means unknown, not free.");
		warnings.add(
				"Property locations are not independently verified and results may be outside the requested destination. Confirm the address before booking.");
		warnings.add(
				"Unverified-location stays are excluded from the budget; a zero lodging estimate does not mean lodging is free.");
		if (guests.ages().contains(0)) {
			warnings.add("Google Hotels treats children under age 1 as age 1.");
		}
		try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
			var locationWarnings = new ArrayList<String>();
			var centerFuture = CompletableFuture.supplyAsync(
					() -> DestinationLocation.resolve(client, destination, locationWarnings, "stay"), executor);
			var hotelFuture = CompletableFuture.supplyAsync(() -> client.request(params), executor);
			var rentalParams = new LinkedHashMap<>(params);
			rentalParams.put("vacation_rentals", "true");
			var rentalFuture = CompletableFuture.supplyAsync(() -> client.request(rentalParams), executor);
			Coordinates center = centerFuture.join();
			warnings.addAll(locationWarnings);
			for (boolean rental : List.of(false, true)) {
				String type = rental ? "vacation rental" : "hotel";
				try {
					JsonNode response = (rental ? rentalFuture : hotelFuture).join();
					Instant observed = Instant.now();
					int count = 0;
					int omitted = 0;
					int outside = 0;
					int missingSource = 0;
					int reviewExcluded = 0;
					for (JsonNode property : response.path("properties")) {
						if (property.path("name").asText("").isBlank()) {
							continue;
						}
						Double rating = SerpApiMapsAttractions.rating(property.path("overall_rating"));
						Integer reviews = SerpApiMapsAttractions.reviews(property.path("reviews"));
						if (!ReviewQuality.meetsThreshold(rating, reviews)) {
							reviewExcluded++;
							continue;
						}
						String link = property.path("link").asText("");
						if (!SerpApiSearchClient.isPublicLink(link)) {
							missingSource++;
							continue;
						}
						Coordinates propertyCoordinates = DestinationLocation
								.coordinates(property.path("gps_coordinates"));
						Double distance = center != null && propertyCoordinates != null
								? DestinationLocation.distanceKm(center, propertyCoordinates)
								: null;
						if (distance != null && distance > properties.getStaySearchRadiusKm()) {
							outside++;
							continue;
						}
						if (count >= Math.max(1, maxOptions)) {
							omitted++;
							continue;
						}
						JsonNode nightly = property.path("rate_per_night").path("extracted_lowest");
						JsonNode total = property.path("total_rate").path("extracted_lowest");
						String address = property.path("address").isTextual()
								? property.path("address").asText().trim()
								: "";
						options.add(new VacationPlanModels.HotelOption(property.path("name").asText(),
								nightly.isNumber() ? nightly.asDouble() : 0, request.currency(), rating,
								address.isBlank() ? "Location unverified" : address + " (location unverified)", null,
								type, total.isNumber() ? total.asDouble() : null, link, observed, true, distance,
								reviews));
						count++;
					}
					if (count == 0) {
						warnings.add("No " + type + " results available to display.");
					}
					if (outside > 0) {
						warnings.add("Excluded " + outside + " " + type + " results outside the "
								+ properties.getStaySearchRadiusKm() + " km search radius.");
					}
					if (reviewExcluded > 0) {
						warnings.add(ReviewQuality.exclusionWarning(type, reviewExcluded));
					}
					if (missingSource > 0) {
						warnings.add("Excluded " + missingSource + " " + type
								+ " results without a valid property source link.");
					}
					if (omitted > 0) {
						warnings.add("Showing " + count + " " + type + " results; " + omitted
								+ " more returned results exceed the configured limit.");
					}
					if (!response.path("serpapi_pagination").path("next_page_token").asText("").isBlank()) {
						warnings.add("More " + type + " results may be available; only the first page was searched.");
					}
				} catch (RuntimeException ex) {
					warnings.add("Google Hotels " + type
							+ " search failed; check SerpApi credentials, quota and connectivity.");
				}
			}
		}
		warnings.add("Vacation rentals are not necessarily Airbnb listings; confirm the provider before booking.");
		if (options.stream().noneMatch(option -> option.totalStayPrice() != null || option.nightlyRate() > 0)) {
			warnings.add("No lodging prices are available; lodging is excluded from the budget.");
		}
		return new VacationPlanModels.HotelOptions(options, warnings);
	}

}
