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
import com.shauli.vacationplanner.model.VacationPlanModels;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

final class DestinationLocation {
	private DestinationLocation() {
	}

	static Coordinates resolve(SerpApiSearchClient client, VacationPlanModels.DestinationOption destination,
			List<String> warnings, String kind) {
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
				warnings.add(Character.toUpperCase(kind.charAt(0)) + kind.substring(1) + " distance filter uses "
						+ resolvedName + " as the destination center."
						+ (matches > 1
								? " Multiple locations matched; specify the region or country to disambiguate."
								: "")
						+ " Confirm this is your intended destination.");
				return center;
			}
			warnings.add("Could not resolve the destination to a city with coordinates; " + kind
					+ " distance filtering was not applied.");
		} catch (TravelSearchException ex) {
			warnings.add("Destination location lookup failed; " + kind + " distance filtering was not applied. "
					+ ex.getMessage());
		}
		return null;
	}

	private static String normalize(String value) {
		return Normalizer.normalize(value, Normalizer.Form.NFD).replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT)
				.trim();
	}

	private static boolean matchesQualifier(String canonicalName, String qualifier) {
		List<String> parts = Arrays.stream(canonicalName.split(",")).map(DestinationLocation::normalize).toList();
		return Arrays.stream(qualifier.split(",")).map(DestinationLocation::normalize).allMatch(parts::contains);
	}

	static Coordinates coordinates(JsonNode node) {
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

	static double distanceKm(Coordinates a, Coordinates b) {
		double lat1 = Math.toRadians(a.latitude());
		double lat2 = Math.toRadians(b.latitude());
		double deltaLat = lat2 - lat1;
		double deltaLon = Math.toRadians(b.longitude() - a.longitude());
		double haversine = Math.pow(Math.sin(deltaLat / 2), 2)
				+ Math.cos(lat1) * Math.cos(lat2) * Math.pow(Math.sin(deltaLon / 2), 2);
		return 2 * 6371.0088 * Math.asin(Math.sqrt(Math.min(1, haversine)));
	}

	record Coordinates(double latitude, double longitude) {
	}
}
