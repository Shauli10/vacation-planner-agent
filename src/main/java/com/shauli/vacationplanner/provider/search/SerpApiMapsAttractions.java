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

import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;

import com.fasterxml.jackson.databind.JsonNode;
import com.shauli.vacationplanner.VacationPlannerProperties;
import com.shauli.vacationplanner.model.VacationPlanModels;
import com.shauli.vacationplanner.support.ReviewQuality;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class SerpApiMapsAttractions {
	private static final Logger log = LoggerFactory.getLogger(SerpApiMapsAttractions.class);
	private final SerpApiSearchClient client;
	private final VacationPlannerProperties properties;

	public SerpApiMapsAttractions(SerpApiSearchClient client, VacationPlannerProperties properties) {
		this.client = client;
		this.properties = properties;
	}

	public VacationPlanModels.AttractionOptions search(VacationPlanModels.DestinationOption destination) {
		return search(destination, List.of());
	}

	public VacationPlanModels.AttractionOptions search(VacationPlanModels.DestinationOption destination,
			List<String> preferences) {
		var options = new ArrayList<VacationPlanModels.AttractionOption>();
		var warnings = new ArrayList<String>();
		warnings.add(
				"Google Maps attraction prices, durations and opening hours are unverified; zero estimates mean unknown, not free.");
		warnings.add("Attraction opening and availability during your travel dates are unverified.");
		warnings.add("Attraction locations and distances use provider coordinates and are not independently verified.");
		var center = DestinationLocation.resolve(client, destination, warnings, "attraction");
		var params = new LinkedHashMap<String, String>();
		params.put("engine", "google_maps");
		params.put("type", "search");
		String location = destination.name();
		if (!location.contains(",") && destination.country() != null && !destination.country().isBlank()
				&& !location.equalsIgnoreCase(destination.country())) {
			location += ", " + destination.country();
		}
		String interests = preferences == null
				? ""
				: preferences.stream().filter(value -> value != null && !value.isBlank()).map(String::trim)
						.reduce((left, right) -> left + " " + right).orElse("");
		params.put("q", (interests.isEmpty() ? "tourist attractions" : interests + " attractions") + " " + location);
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
			var unknownDistances = new ArrayList<String>();
			int missingSource = 0;
			int missingTitle = 0;
			int reviewExcluded = 0;
			for (JsonNode result : results) {
				if (!result.path("title").isTextual() || result.path("title").asText().isBlank()) {
					missingTitle++;
					continue;
				}
				String title = result.path("title").asText().trim();
				Double rating = rating(result.path("rating"));
				Integer reviews = reviews(result.path("reviews"));
				if (!ReviewQuality.meetsThreshold(rating, reviews)) {
					reviewExcluded++;
					continue;
				}
				String source = source(result, title);
				if (source == null) {
					missingSource++;
					continue;
				}
				var coordinates = DestinationLocation.coordinates(result.path("gps_coordinates"));
				if (coordinates == null) {
					unknownDistances.add(title);
				} else if (center != null && DestinationLocation.distanceKm(center, coordinates) > properties
						.getAttractionSearchRadiusKm()) {
					outside++;
					continue;
				}
				String category = result.path("type").isTextual() && !result.path("type").asText().isBlank()
						? result.path("type").asText().trim()
						: "Attraction";
				options.add(new VacationPlanModels.AttractionOption(title, category, 0, 0, source, rating, reviews,
						text(result.path("description")), imageUrl(result.path("thumbnail"))));
			}
			if (outside > 0) {
				warnings.add("Excluded " + outside + " attraction results outside the "
						+ properties.getAttractionSearchRadiusKm() + " km search radius.");
			}
			if (reviewExcluded > 0) {
				warnings.add(ReviewQuality.exclusionWarning("attraction", reviewExcluded));
			}
			if (!unknownDistances.isEmpty()) {
				warnings.add("Attractions with missing or invalid coordinates; distance could not be checked: "
						+ String.join(", ", unknownDistances) + ".");
			}
			if (missingSource > 0) {
				warnings.add("Excluded " + missingSource + " attraction results without a valid source link.");
			}
			if (missingTitle > 0) {
				warnings.add("Excluded " + missingTitle + " attraction results without a usable title.");
			}
			if (!response.path("serpapi_pagination").path("next").asText("").isBlank()
					|| !response.path("serpapi_pagination").path("next_page_token").asText("").isBlank()) {
				warnings.add("More attraction results may be available; only the first page was searched.");
			}
			if (options.isEmpty()) {
				warnings.add("No usable Google Maps attraction results available.");
			}
		} catch (TravelSearchException ex) {
			log.warn("Google Maps attraction search failed: {}", ex.getMessage());
			warnings.add(
					"Google Maps attraction search failed or returned an invalid response; check SerpApi credentials, quota and connectivity.");
		}
		return new VacationPlanModels.AttractionOptions(options, warnings);
	}

	static Double rating(JsonNode value) {
		if (!value.isNumber()) {
			return null;
		}
		double rating = value.doubleValue();
		return Double.isFinite(rating) && rating >= 0 && rating <= 5 ? rating : null;
	}

	static Integer reviews(JsonNode value) {
		return value.isIntegralNumber() && value.canConvertToInt() && value.intValue() >= 0 ? value.intValue() : null;
	}

	static String text(JsonNode value) {
		return value.isTextual() && !value.asText().isBlank() ? value.asText().trim() : null;
	}

	private static String imageUrl(JsonNode value) {
		String link = text(value);
		if (link == null || !safeWebsite(link)) {
			return null;
		}
		URI uri = URI.create(link);
		String host = uri.getHost().toLowerCase(Locale.ROOT);
		String path;
		try {
			path = URLDecoder.decode(uri.getRawPath(), StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
		} catch (IllegalArgumentException ex) {
			return null;
		}
		if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getRawQuery() != null || uri.getRawFragment() != null
				|| !host.contains(".") || host.matches("[0-9.]+") || host.endsWith(".local")
				|| host.endsWith(".localhost") || host.endsWith(".internal")
				|| path.matches(".*(token|api[_-]?key|secret|credential|signature).*")) {
			return null;
		}
		return link;
	}

	static String source(JsonNode result, String title) {
		String website = result.path("website").isTextual() ? result.path("website").asText().trim() : "";
		if (safeWebsite(website)) {
			return website;
		}
		String placeId = result.path("place_id").isTextual() ? result.path("place_id").asText() : "";
		if (!placeId.matches("[A-Za-z0-9_-]+")) {
			return null;
		}
		return "https://www.google.com/maps/search/?api=1&query=" + URLEncoder.encode(title, StandardCharsets.UTF_8)
				+ "&query_place_id=" + placeId;
	}

	private static boolean safeWebsite(String website) {
		if (!SerpApiSearchClient.isPublicLink(website)) {
			return false;
		}
		URI uri = URI.create(website);
		String host = uri.getHost().toLowerCase(Locale.ROOT);
		if ("serpapi.com".equals(host) || host.endsWith(".serpapi.com")) {
			return false;
		}
		try {
			String query = uri.getRawQuery();
			if (query != null) {
				for (String parameter : query.split("&")) {
					String name = URLDecoder.decode(parameter.split("=", 2)[0], StandardCharsets.UTF_8);
					if ("api_key".equalsIgnoreCase(name) || "apikey".equalsIgnoreCase(name)
							|| "api-key".equalsIgnoreCase(name)) {
						return false;
					}
				}
			}
			return true;
		} catch (IllegalArgumentException ex) {
			return false;
		}
	}
}
