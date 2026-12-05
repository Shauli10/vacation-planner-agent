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

import java.time.LocalDate;
import java.util.List;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shauli.vacationplanner.location.LocationIndex;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"embabel.vacation.providers.mode=stub"})
@AutoConfigureMockMvc
class TripControllerTest {
	@MockitoBean
	LocationIndex locationIndex;
	@Autowired
	MockMvc mvc;
	@Autowired
	ObjectMapper mapper;

	@Test
	void servesUiAndRunsRealPlannerWithStructuredInput() throws Exception {
		mvc.perform(get("/")).andExpect(status().isOk()).andExpect(forwardedUrl("index.html"));
		mvc.perform(get("/index.html")).andExpect(status().isOk())
				.andExpect(content().string(org.hamcrest.Matchers.containsString("Your trip details")));
		mvc.perform(post("/api/trips").contentType(MediaType.APPLICATION_JSON)
				.content(mapper.writeValueAsString(validForm()))).andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("COMPLETED"))
				.andExpect(jsonPath("$.selectedDestination.name").value("Barcelona"))
				.andExpect(jsonPath("$.hotels[0].name").exists()).andExpect(jsonPath("$.flights[0].carrier").exists());
	}

	@Test
	void streamsCategoriesAndFinalPlanFromRealPlanner() throws Exception {
		var result = mvc
				.perform(post("/api/trips/stream").contentType(MediaType.APPLICATION_JSON)
						.content(mapper.writeValueAsString(validForm())))
				.andExpect(request().asyncStarted()).andReturn();
		var response = mvc.perform(asyncDispatch(result)).andExpect(status().isOk()).andReturn().getResponse();
		var events = response.getContentAsString().lines().map(line -> {
			try {
				return mapper.readTree(line);
			} catch (Exception ex) {
				throw new IllegalStateException(ex);
			}
		}).toList();
		assertThat(events).extracting(event -> event.path("type").asText()).containsExactlyInAnyOrder("destination",
				"flights", "stays", "attractions", "complete");
		assertThat(events.getLast().path("value").path("status").asText()).isEqualTo("COMPLETED");
		var attractions = events.stream().filter(event -> "attractions".equals(event.path("type").asText())).findFirst()
				.orElseThrow().path("value");
		assertThat(attractions.path("items").isArray()).isTrue();
		assertThat(attractions.path("warnings").isArray()).isTrue();
		assertThat(attractions.path("items")).isEqualTo(events.getLast().path("value").path("attractions"));
		assertThat(events.getLast().path("value").path("budget").path("activities").asDouble()).isZero();
		var responsePlan = mvc
				.perform(post("/api/trips").contentType(MediaType.APPLICATION_JSON)
						.content(mapper.writeValueAsString(validForm())))
				.andExpect(status().isOk()).andReturn().getResponse();
		assertThat(mapper.readTree(responsePlan.getContentAsString()).path("attractions"))
				.isEqualTo(attractions.path("items"));
	}

	@Test
	void rejectsMissingAgesAndPastDatesBeforePlanning() throws Exception {
		var date = LocalDate.now().minusDays(2);
		var form = new TripController.FormRequest("", "Barcelona", date, date.plusDays(2), 2, 2, List.of(12), null,
				"USD", "", false);
		mvc.perform(post("/api/trips").contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(form)))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.validationErrors[*].field",
						org.hamcrest.Matchers.hasItems("origin", "startDate", "childrenAges")));
		var stream = mvc.perform(post("/api/trips/stream").contentType(MediaType.APPLICATION_JSON)
				.content(mapper.writeValueAsString(form))).andExpect(request().asyncStarted()).andReturn();
		mvc.perform(asyncDispatch(stream)).andExpect(status().isBadRequest()).andExpect(jsonPath(
				"$.validationErrors[*].field", org.hamcrest.Matchers.hasItems("origin", "startDate", "childrenAges")));
	}

	@Test
	void rejectsInvalidDatesInfantsAndMalformedInput() throws Exception {
		var date = LocalDate.now().plusDays(5);
		var form = new TripController.FormRequest("NJ", "Barcelona", date, date, 1, 1, List.of(1), null, "USD", "",
				false);
		mvc.perform(post("/api/trips").contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(form)))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.validationErrors[*].field",
						org.hamcrest.Matchers.hasItems("endDate", "childrenAges")));
		mvc.perform(
				post("/api/trips").contentType(MediaType.APPLICATION_JSON).content("{\"startDate\":\"not-a-date\"}"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.message").value("Invalid request or date format."));
	}

	@Test
	void rejectsExcessiveOrNegativeFlightDateFlexibility() throws Exception {
		var date = LocalDate.now().plusDays(5);
		var form = new TripController.FormRequest("NYC", "Barcelona", date, date.plusDays(2), 1, 0, List.of(), null,
				"USD", "", false, true, false, false, 3, 0, 0, -1);
		mvc.perform(post("/api/trips").contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(form)))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.validationErrors[0].field").value("flightDateFlexibility"));
	}

	@Test
	void supportsStayWithoutOriginAndInfantAndSkipsOtherResults() throws Exception {
		var date = LocalDate.now().plusDays(5);
		var form = new TripController.FormRequest(null, "Barcelona", date, date.plusDays(2), 1, 1, List.of(1), null,
				"USD", "", false, false, true, false);
		mvc.perform(post("/api/trips").contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(form)))
				.andExpect(status().isOk()).andExpect(jsonPath("$.hotels[0].name").exists())
				.andExpect(jsonPath("$.flights").isEmpty()).andExpect(jsonPath("$.dailyPlans").isEmpty())
				.andExpect(jsonPath("$.budget").doesNotExist());
	}

	@Test
	void supportsAttractionsWithoutOriginOrChildAgesAndRejectsNoSelection() throws Exception {
		var date = LocalDate.now().plusDays(5);
		var form = new TripController.FormRequest(null, "Barcelona", date, date.plusDays(2), 1, 1, List.of(), null,
				"USD", "", false, false, false, true);
		mvc.perform(post("/api/trips").contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(form)))
				.andExpect(status().isOk()).andExpect(jsonPath("$.dailyPlans[0]").exists())
				.andExpect(jsonPath("$.flights").isEmpty()).andExpect(jsonPath("$.hotels").isEmpty());
		var none = new TripController.FormRequest(null, "Barcelona", date, date.plusDays(2), 1, 0, List.of(), null,
				"USD", "", false, false, false, false);
		mvc.perform(post("/api/trips").contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(none)))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.validationErrors[0].field").value("searchTypes"));
	}

	private TripController.FormRequest validForm() {
		var start = LocalDate.now().plusDays(30);
		return new TripController.FormRequest("Newark", "Barcelona", start, start.plusDays(2), 2, 2, List.of(10, 12),
				3000.0, "USD", "Near Camp Nou", false);
	}
}
