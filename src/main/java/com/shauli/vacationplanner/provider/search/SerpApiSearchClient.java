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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
public class SerpApiSearchClient {
	private static final Logger log = LoggerFactory.getLogger(SerpApiSearchClient.class);

	private final RestClient client;
	private final String apiKey;
	private final LookupCache cache;

	@Autowired
	public SerpApiSearchClient(@Value("${embabel.vacation.search.api-key:}") String apiKey, LookupCache cache) {
		this.apiKey = apiKey;
		this.cache = cache;
		var factory = new SimpleClientHttpRequestFactory();
		factory.setConnectTimeout(5000);
		factory.setReadTimeout(60000);
		this.client = RestClient.builder().baseUrl("https://serpapi.com").requestFactory(factory).build();
	}

	SerpApiSearchClient(RestClient client, String apiKey) {
		this(client, apiKey, null);
	}

	SerpApiSearchClient(RestClient client, String apiKey, LookupCache cache) {
		this.client = client;
		this.apiKey = apiKey;
		this.cache = cache;
	}

	public SerpApiSearchClient(String apiKey) {
		this(apiKey, null);
	}

	public List<SearchResult> search(String query) {
		JsonNode response = request(Map.of("engine", "google", "q", query, "num", "6"));
		var results = new ArrayList<SearchResult>();
		for (JsonNode item : response.path("organic_results")) {
			String title = item.path("title").asText("");
			String link = item.path("link").asText("");
			if (!title.isBlank() && isPublicLink(link)) {
				results.add(new SearchResult(title, link, item.path("snippet").asText("")));
			}
			if (results.size() == 6) {
				break;
			}
		}
		if (results.isEmpty()) {
			throw new TravelSearchException("SerpApi returned no usable search results.");
		}
		return List.copyOf(results);
	}

	public JsonNode request(Map<String, String> parameters) {
		if (apiKey == null || apiKey.isBlank()) {
			throw new TravelSearchException("SerpApi requires SERPAPI_API_KEY.");
		}
		JsonNode response;
		long start = System.nanoTime();
		try {
			response = client.get().uri(builder -> {
				builder.path("/search.json");
				parameters.forEach(builder::queryParam);
				return builder.queryParam("api_key", apiKey).build();
			}).retrieve().body(JsonNode.class);
		} catch (RestClientException ex) {
			// The underlying exception may contain the authenticated request URL.
			throw new TravelSearchException(
					"SerpApi search request failed; check credentials, quota and connectivity.");
		} finally {
			log.info("SerpApi {} request took {} ms", parameters.getOrDefault("engine", "search"),
					(System.nanoTime() - start) / 1_000_000);
		}
		if (response != null && "google_flights_autocomplete".equals(parameters.get("engine"))
				&& "Google Flights Autocomplete hasn't returned any results for this query."
						.equals(response.path("error").asText())) {
			return JsonNodeFactory.instance.objectNode().set("suggestions", JsonNodeFactory.instance.arrayNode());
		}
		if (response == null || response.has("error")) {
			throw new TravelSearchException("SerpApi returned an error response.");
		}
		return response;
	}

	public JsonNode locations(String query) {
		return cache == null
				? fetchLocations(query)
				: cache.get("locations", query, () -> fetchLocations(query), response -> {
					if (!response.isArray()) {
						return false;
					}
					for (JsonNode place : response) {
						JsonNode gps = place.path("gps");
						if ("City".equalsIgnoreCase(place.path("target_type").asText())
								&& place.path("name").asText("").trim().equalsIgnoreCase(query.trim()) && gps.isArray()
								&& gps.size() == 2 && gps.get(0).isNumber() && gps.get(1).isNumber()
								&& Math.abs(gps.get(0).asDouble()) <= 180 && Math.abs(gps.get(1).asDouble()) <= 90) {
							return true;
						}
					}
					return false;
				});
	}

	private JsonNode fetchLocations(String query) {
		JsonNode response;
		long start = System.nanoTime();
		try {
			response = client.get().uri(
					builder -> builder.path("/locations.json").queryParam("q", query).queryParam("limit", 100).build())
					.retrieve().body(JsonNode.class);
		} catch (RestClientException ex) {
			throw new TravelSearchException("SerpApi location lookup failed; check connectivity.");
		} finally {
			log.info("SerpApi location lookup took {} ms", (System.nanoTime() - start) / 1_000_000);
		}
		if (response == null || !response.isArray()) {
			throw new TravelSearchException("SerpApi location lookup returned an invalid response.");
		}
		return response;
	}

	public JsonNode flightAutocomplete(String query) {
		var params = Map.of("engine", "google_flights_autocomplete", "q", query, "hl", "en");
		return cache == null
				? request(params)
				: cache.get("airport", query, () -> request(params),
						response -> response.path("suggestions").isArray() && !response.path("suggestions").isEmpty()
								&& response.path("suggestions").get(0).path("id").asText("")
										.matches("[A-Z]{3}|/[mg]/[A-Za-z0-9_]+"));
	}

	public static boolean isPublicLink(String link) {
		try {
			URI uri = URI.create(link);
			return ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
					&& uri.getHost() != null && uri.getUserInfo() == null;
		} catch (IllegalArgumentException ex) {
			return false;
		}
	}

	public record SearchResult(String title, String url, String snippet) {
	}
}
