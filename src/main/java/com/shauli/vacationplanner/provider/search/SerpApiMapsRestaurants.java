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

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;

import com.fasterxml.jackson.databind.JsonNode;
import com.shauli.vacationplanner.VacationPlannerProperties;
import com.shauli.vacationplanner.model.VacationPlanModels;
import com.shauli.vacationplanner.support.ReviewQuality;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class SerpApiMapsRestaurants {
	private static final Logger log = LoggerFactory.getLogger(SerpApiMapsRestaurants.class);
	private final SerpApiSearchClient client;
	private final VacationPlannerProperties properties;

	public SerpApiMapsRestaurants(SerpApiSearchClient client, VacationPlannerProperties properties) {
		this.client = client;
		this.properties = properties;
	}

	public VacationPlanModels.RestaurantOptions search(VacationPlanModels.DestinationOption destination) {
		var items = new ArrayList<VacationPlanModels.RestaurantOption>();
		var warnings = new ArrayList<String>();
		warnings.add("Restaurant suggestions are not reservations; opening hours, meal service, dietary suitability, "
				+ "prices and availability must be checked with the restaurant.");
		warnings.add("Restaurant search does not apply trip preferences or dietary requirements; verify suitability.");
		var center = DestinationLocation.resolve(client, destination, warnings, "restaurant");
		var params = new LinkedHashMap<String, String>();
		params.put("engine", "google_maps");
		params.put("type", "search");
		String location = destination.name();
		if (!location.contains(",") && destination.country() != null && !destination.country().isBlank()
				&& !location.equalsIgnoreCase(destination.country())) {
			location += ", " + destination.country();
		}
		params.put("q", "restaurants " + location);
		if (center != null) {
			params.put("ll", "@" + center.latitude() + "," + center.longitude() + ",14z");
		}
		try {
			JsonNode response = client.request(params);
			if (response == null || !response.isObject() || response.has("error")
					|| (response.has("search_metadata")
							&& !response.path("search_metadata").path("status").isMissingNode()
							&& !"Success".equalsIgnoreCase(response.path("search_metadata").path("status").asText()))) {
				throw new TravelSearchException("Invalid Google Maps response.");
			}
			JsonNode results = response.path("local_results");
			if (!results.isArray() && !(results.isMissingNode()
					&& "Success".equalsIgnoreCase(response.path("search_metadata").path("status").asText()))) {
				throw new TravelSearchException("Invalid Google Maps results.");
			}
			int outside = 0;
			int unlocated = 0;
			int excluded = 0;
			int reviewExcluded = 0;
			var seen = new HashSet<String>();
			for (JsonNode result : results) {
				String title = SerpApiMapsAttractions.text(result.path("title"));
				if (title == null || result.path("permanently_closed").asBoolean(false)
						|| result.path("temporarily_closed").asBoolean(false)) {
					excluded++;
					continue;
				}
				Double rating = SerpApiMapsAttractions.rating(result.path("rating"));
				Integer reviews = SerpApiMapsAttractions.reviews(result.path("reviews"));
				if (!ReviewQuality.meetsThreshold(rating, reviews)) {
					reviewExcluded++;
					continue;
				}
				String source = SerpApiMapsAttractions.source(result, title);
				if (source == null) {
					excluded++;
					continue;
				}
				var coordinates = DestinationLocation.coordinates(result.path("gps_coordinates"));
				if (coordinates == null) {
					unlocated++;
				} else if (center != null && DestinationLocation.distanceKm(center, coordinates) > properties
						.getAttractionSearchRadiusKm()) {
					outside++;
					continue;
				}
				String address = SerpApiMapsAttractions.text(result.path("address"));
				String key = (title + "|" + (address == null ? "" : address)).toLowerCase(Locale.ROOT);
				if (!seen.add(key)) {
					continue;
				}
				items.add(new VacationPlanModels.RestaurantOption(title,
						SerpApiMapsAttractions.text(result.path("type")), address, source, rating, reviews));
			}
			if (outside > 0) {
				warnings.add("Excluded " + outside + " restaurant results outside the "
						+ properties.getAttractionSearchRadiusKm() + " km search radius.");
			}
			if (reviewExcluded > 0) {
				warnings.add(ReviewQuality.exclusionWarning("restaurant", reviewExcluded));
			}
			if (unlocated > 0) {
				warnings.add(unlocated + " restaurant results have unknown distance from the destination.");
			}
			if (excluded > 0) {
				warnings.add("Excluded " + excluded + " closed or unusable restaurant results.");
			}
			if (!response.path("serpapi_pagination").path("next").asText("").isBlank()
					|| !response.path("serpapi_pagination").path("next_page_token").asText("").isBlank()) {
				warnings.add("More restaurant results may be available; only the first page was searched.");
			}
			if (items.isEmpty()) {
				warnings.add("No usable Google Maps restaurant results available.");
			}
		} catch (TravelSearchException ex) {
			log.warn("Google Maps restaurant search failed: {}", ex.getMessage());
			warnings.add("Google Maps restaurant search failed or returned an invalid response; check SerpApi "
					+ "credentials, quota and connectivity.");
		}
		return new VacationPlanModels.RestaurantOptions(items, warnings);
	}
}
