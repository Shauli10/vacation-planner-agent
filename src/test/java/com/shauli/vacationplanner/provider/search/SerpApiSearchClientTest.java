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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.queryParam;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class SerpApiSearchClientTest {

	@Test
	void cachesSuccessfulLookupResponsesAcrossClientInstances(@TempDir java.nio.file.Path directory) {
		var builder = RestClient.builder().baseUrl("https://serpapi.com");
		var server = MockRestServiceServer.bindTo(builder).build();
		server.expect(queryParam("engine", "google_flights_autocomplete")).andRespond(
				withSuccess("{\"suggestions\":[{\"id\":\"BCN\",\"name\":\"Barcelona\"}]}", MediaType.APPLICATION_JSON));
		server.expect(queryParam("limit", "100"))
				.andRespond(withSuccess("[{\"name\":\"Barcelona\",\"target_type\":\"City\",\"gps\":[2.17,41.38]}]",
						MediaType.APPLICATION_JSON));
		var path = directory.resolve("cache.sqlite");
		var first = new SerpApiSearchClient(builder.build(), "test-placeholder",
				new LookupCache(path, java.time.Clock.systemUTC()));
		first.flightAutocomplete("Barcelona");
		first.locations("Barcelona");
		var second = new SerpApiSearchClient(builder.build(), "test-placeholder",
				new LookupCache(path, java.time.Clock.systemUTC()));
		assertThat(second.flightAutocomplete("barcelona").path("suggestions").get(0).path("id").asText())
				.isEqualTo("BCN");
		assertThat(second.locations("barcelona")).hasSize(1);
		server.verify();
	}

	@Test
	void mapsOrganicResultsAndRejectsInvalidLinks() {
		var builder = RestClient.builder().baseUrl("https://serpapi.com");
		var server = MockRestServiceServer.bindTo(builder).build();
		server.expect(queryParam("engine", "google")).andExpect(queryParam("q", "warm%20destinations"))
				.andRespond(withSuccess(
						"""
								{"organic_results":[
								  {"title":"Puerto Rico guide","link":"https://example.org/puerto-rico","snippet":"Warm beaches"},
								  {"title":"Invalid link","link":"javascript:alert(1)"},
								  {"title":"Missing link"}
								]}
								""",
						MediaType.APPLICATION_JSON));
		var results = new SerpApiSearchClient(builder.build(), "test-placeholder").search("warm destinations");
		assertThat(results).containsExactly(new SerpApiSearchClient.SearchResult("Puerto Rico guide",
				"https://example.org/puerto-rico", "Warm beaches"));
		server.verify();
	}

	@Test
	void requiresCredentialsWithoutCallingSearch() {
		assertThatThrownBy(() -> new SerpApiSearchClient("").search("warm destinations"))
				.isInstanceOf(IllegalStateException.class).hasMessageContaining("SERPAPI_API_KEY");
	}

	@Test
	void surfacesHttpFailureWithoutExposingRequestCredentials() {
		var builder = RestClient.builder().baseUrl("https://serpapi.com");
		var server = MockRestServiceServer.bindTo(builder).build();
		server.expect(queryParam("engine", "google")).andRespond(withStatus(HttpStatus.UNAUTHORIZED));
		assertThatThrownBy(() -> new SerpApiSearchClient(builder.build(), "test-placeholder").search("travel"))
				.isInstanceOf(IllegalStateException.class).hasMessageContaining("SerpApi search request failed")
				.hasMessageNotContaining("test-placeholder").hasCause(null);
	}

	@Test
	void surfacesApiErrorsAndEmptyResults() {
		var builder = RestClient.builder().baseUrl("https://serpapi.com");
		var server = MockRestServiceServer.bindTo(builder).build();
		server.expect(queryParam("engine", "google"))
				.andRespond(withSuccess("{\"error\":\"quota exhausted\"}", MediaType.APPLICATION_JSON));
		server.expect(queryParam("engine", "google"))
				.andRespond(withSuccess("{\"organic_results\":[]}", MediaType.APPLICATION_JSON));
		var client = new SerpApiSearchClient(builder.build(), "test-placeholder");
		assertThatThrownBy(() -> client.search("travel")).hasMessage("SerpApi returned an error response.");
		assertThatThrownBy(() -> client.search("travel")).hasMessage("SerpApi returned no usable search results.");
	}

	@Test
	void autocompleteNoResultsAreNotCachedButOtherErrorsStillFail(@TempDir java.nio.file.Path directory) {
		var builder = RestClient.builder().baseUrl("https://serpapi.com");
		var server = MockRestServiceServer.bindTo(builder).build();
		String noResults = "{\"error\":\"Google Flights Autocomplete hasn't returned any results for this query.\"}";
		server.expect(queryParam("q", "unmatched")).andRespond(withSuccess(noResults, MediaType.APPLICATION_JSON));
		server.expect(queryParam("q", "unmatched")).andRespond(withSuccess(noResults, MediaType.APPLICATION_JSON));
		server.expect(queryParam("q", "quota"))
				.andRespond(withSuccess("{\"error\":\"quota exhausted\"}", MediaType.APPLICATION_JSON));
		var client = new SerpApiSearchClient(builder.build(), "test-placeholder",
				new LookupCache(directory.resolve("cache.sqlite"), java.time.Clock.systemUTC()));
		assertThat(client.flightAutocomplete("unmatched").path("suggestions")).isEmpty();
		assertThat(client.flightAutocomplete("unmatched").path("suggestions")).isEmpty();
		assertThatThrownBy(() -> client.flightAutocomplete("quota")).hasMessage("SerpApi returned an error response.");
		server.verify();
	}

	@Test
	void noResultsMessageDoesNotSuppressErrorsForOtherEngines() {
		var builder = RestClient.builder().baseUrl("https://serpapi.com");
		var server = MockRestServiceServer.bindTo(builder).build();
		server.expect(queryParam("engine", "google"))
				.andRespond(withSuccess(
						"{\"error\":\"Google Flights Autocomplete hasn't returned any results for this query.\"}",
						MediaType.APPLICATION_JSON));
		assertThatThrownBy(() -> new SerpApiSearchClient(builder.build(), "test-placeholder").search("travel"))
				.hasMessage("SerpApi returned an error response.");
		server.verify();
	}
}
