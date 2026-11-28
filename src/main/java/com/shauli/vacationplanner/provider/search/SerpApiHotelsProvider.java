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

import com.fasterxml.jackson.databind.JsonNode;
import com.shauli.vacationplanner.VacationPlannerProperties;
import com.shauli.vacationplanner.model.VacationPlanModels;
import com.shauli.vacationplanner.provider.VacationProviders;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.text.Normalizer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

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
				"Google Hotels prices and availability may change; SerpApi may return results cached up to one hour. Verify occupancy, taxes, fees and booking details. A zero nightly rate or rating means unknown, not free.");
		warnings.add(
				"Property locations are not independently verified and results may be outside the requested destination. Confirm the address before booking.");
		warnings.add(
				"Unverified-location stays are excluded from the budget; a zero lodging estimate does not mean lodging is free.");
		if (guests.ages().contains(0)) {
			warnings.add("Google Hotels treats children under age 1 as age 1.");
		}
		try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
			var locationWarnings = new ArrayList<String>();
			var centerFuture = CompletableFuture.supplyAsync(() -> resolveDestination(destination, locationWarnings),
					executor);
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
					for (JsonNode property : response.path("properties")) {
						if (property.path("name").asText("").isBlank()) {
							continue;
						}
						String link = property.path("link").asText("");
						if (!SerpApiSearchClient.isPublicLink(link)) {
							missingSource++;
							continue;
						}
						Coordinates propertyCoordinates = coordinates(property.path("gps_coordinates"));
						Double distance = center != null && propertyCoordinates != null
								? distanceKm(center, propertyCoordinates)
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
								nightly.isNumber() ? nightly.asDouble() : 0, request.currency(),
								property.path("overall_rating").asDouble(0),
								address.isBlank() ? "Location unverified" : address + " (location unverified)", null,
								type, total.isNumber() ? total.asDouble() : null, link, observed, true, distance));
						count++;
					}
					if (count == 0) {
						warnings.add("No " + type + " results available to display.");
					}
					if (outside > 0) {
						warnings.add("Excluded " + outside + " " + type + " results outside the "
								+ properties.getStaySearchRadiusKm() + " km search radius.");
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

	private Coordinates resolveDestination(VacationPlanModels.DestinationOption destination, List<String> warnings) {
		try {
			String city = destination.name().split(",", 2)[0];
			String qualifier = destination.name().contains(",")
					? destination.name().substring(destination.name().indexOf(',') + 1).trim()
					: destination.country();
			JsonNode response = client.locations(city);
			Coordinates center = null;
			String resolvedName = null;
			int matches = 0;
			for (JsonNode place : response) {
				if (!"City".equalsIgnoreCase(place.path("target_type").asText())
						|| !normalize(place.path("name").asText("")).equals(normalize(city))
						|| (qualifier != null && !qualifier.isBlank()
								&& !matchesQualifier(place.path("canonical_name").asText(""), qualifier))) {
					continue;
				}
				JsonNode gps = place.path("gps");
				if (!gps.isArray() || gps.size() != 2 || !gps.get(0).isNumber() || !gps.get(1).isNumber()) {
					continue;
				}
				Coordinates candidate = validCoordinates(gps.get(1).asDouble(), gps.get(0).asDouble());
				if (candidate == null) {
					continue;
				}
				matches++;
				if (center == null) {
					center = candidate;
					resolvedName = place.path("canonical_name").asText();
				}
			}
			if (center != null) {
				warnings.add("Stay distance filter uses " + resolvedName + " as the destination center."
						+ (matches > 1
								? " Multiple locations matched; specify the region or country to disambiguate."
								: "")
						+ " Confirm this is your intended destination.");
				return center;
			}
			warnings.add(
					"Could not resolve the destination to a city with coordinates; stay distance filtering was not applied.");
		} catch (TravelSearchException ex) {
			warnings.add(
					"Destination location lookup failed; stay distance filtering was not applied. " + ex.getMessage());
		}
		return null;
	}

	private static String normalize(String value) {
		return Normalizer.normalize(value, Normalizer.Form.NFD).replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT)
				.trim();
	}

	private static boolean matchesQualifier(String canonicalName, String qualifier) {
		List<String> parts = Arrays.stream(canonicalName.split(",")).map(SerpApiHotelsProvider::normalize).toList();
		return Arrays.stream(qualifier.split(",")).map(SerpApiHotelsProvider::normalize).allMatch(parts::contains);
	}

	private static Coordinates coordinates(JsonNode node) {
		JsonNode latitude = node.path("latitude");
		JsonNode longitude = node.path("longitude");
		if (!latitude.isNumber() || !longitude.isNumber()) {
			return null;
		}
		return validCoordinates(latitude.asDouble(), longitude.asDouble());
	}

	private static Coordinates validCoordinates(double lat, double lon) {
		if (!Double.isFinite(lat) || !Double.isFinite(lon) || Math.abs(lat) > 90 || Math.abs(lon) > 180) {
			return null;
		}
		return new Coordinates(lat, lon);
	}

	private static double distanceKm(Coordinates a, Coordinates b) {
		double lat1 = Math.toRadians(a.latitude());
		double lat2 = Math.toRadians(b.latitude());
		double deltaLat = lat2 - lat1;
		double deltaLon = Math.toRadians(b.longitude() - a.longitude());
		double haversine = Math.pow(Math.sin(deltaLat / 2), 2)
				+ Math.cos(lat1) * Math.cos(lat2) * Math.pow(Math.sin(deltaLon / 2), 2);
		return 2 * 6371.0088 * Math.asin(Math.sqrt(Math.min(1, haversine)));
	}

	private record Coordinates(double latitude, double longitude) {
	}
}
