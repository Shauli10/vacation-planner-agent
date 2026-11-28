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
package com.shauli.vacationplanner.web;

import com.shauli.vacationplanner.location.LocationIndex;
import com.shauli.vacationplanner.location.LocationIndex.State;
import com.shauli.vacationplanner.location.LocationIndex.Status;
import com.shauli.vacationplanner.location.LocationIndex.Suggestion;
import com.shauli.vacationplanner.location.LocationIndex.Type;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.sql.SQLException;
import java.time.Duration;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class LocationSuggestionControllerTest {
	private final LocationIndex index = mock(LocationIndex.class);
	private MockMvc mvc;

	@BeforeEach
	void setUp() {
		mvc = MockMvcBuilders.standaloneSetup(new LocationSuggestionController(index)).build();
	}

	@Test
	void validatesTypeAndQueryLength() throws Exception {
		mvc.perform(get("/api/location-suggestions").param("query", "paris")).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.validationErrors[0].field").value("type"));
		mvc.perform(get("/api/location-suggestions").param("query", "paris").param("type", "hotel"))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.validationErrors[0].field").value("type"));
		mvc.perform(get("/api/location-suggestions").param("type", "origin")).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.validationErrors[0].field").value("query"));
		mvc.perform(get("/api/location-suggestions").param("query", "x".repeat(121)).param("type", "origin"))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.validationErrors[0].field").value("query"));
		mvc.perform(get("/api/location-suggestions").param("query", " p ").param("type", "destination"))
				.andExpect(status().isOk()).andExpect(content().json("[]"));
		verifyNoInteractions(index);
	}

	@Test
	void returnsSuggestionsWhenReady() throws Exception {
		when(index.status()).thenReturn(new Status(State.READY, "ready", null));
		when(index.suggest("jfk", Type.ORIGIN)).thenReturn(
				List.of(new Suggestion("JFK", "John F Kennedy International Airport (JFK), New York, United States")));
		mvc.perform(get("/api/location-suggestions").param("query", "jfk").param("type", "Origin"))
				.andExpect(status().isOk()).andExpect(jsonPath("$[0].value").value("JFK"))
				.andExpect(jsonPath("$[0].label")
						.value("John F Kennedy International Airport (JFK), New York, United States"))
				.andExpect(jsonPath("$.length()").value(1))
				.andExpect(header().string("X-Location-Index-Status", "READY"))
				.andExpect(header().string("X-Data-Attribution", org.hamcrest.Matchers.containsString("GeoNames")));
	}

	@Test
	void signalsLoadingDisabledAndFailureWithServiceUnavailable() throws Exception {
		when(index.status())
				.thenReturn(new Status(State.LOADING, "Location suggestions are loading.", Duration.ofSeconds(5)));
		mvc.perform(get("/api/location-suggestions").param("query", "paris").param("type", "destination"))
				.andExpect(status().isServiceUnavailable()).andExpect(header().string("Retry-After", "5"))
				.andExpect(header().string("X-Location-Index-Status", "LOADING"))
				.andExpect(jsonPath("$.status").value("LOADING"))
				.andExpect(jsonPath("$.message").value("Location suggestions are loading."));

		when(index.status()).thenReturn(
				new Status(State.FAILED, "Location suggestions are unavailable: outage.", Duration.ofMinutes(5)));
		mvc.perform(get("/api/location-suggestions").param("query", "paris").param("type", "destination"))
				.andExpect(status().isServiceUnavailable()).andExpect(header().string("Retry-After", "300"))
				.andExpect(jsonPath("$.status").value("FAILED"))
				.andExpect(jsonPath("$.message").value("Location suggestions are unavailable: outage."));

		when(index.status()).thenReturn(new Status(State.DISABLED, "disabled", null));
		mvc.perform(get("/api/location-suggestions").param("query", "paris").param("type", "destination"))
				.andExpect(status().isServiceUnavailable()).andExpect(header().doesNotExist("Retry-After"))
				.andExpect(jsonPath("$.status").value("DISABLED"));
		verify(index, never()).suggest(any(), any());
	}

	@Test
	void reportsLookupErrorsInsteadOfFailingSilently() throws Exception {
		when(index.status()).thenReturn(new Status(State.READY, "ready", null));
		when(index.suggest(any(), any())).thenThrow(new SQLException("disk I/O error"));
		mvc.perform(get("/api/location-suggestions").param("query", "paris").param("type", "destination"))
				.andExpect(status().isInternalServerError()).andExpect(jsonPath("$.status").value("ERROR"));
	}
}