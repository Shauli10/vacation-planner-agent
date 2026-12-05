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
import com.shauli.vacationplanner.model.VacationPlanModels;
import com.shauli.vacationplanner.provider.VacationProviders;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "embabel.vacation.providers.mode=stub")
@AutoConfigureMockMvc
class LoyaltyFlowTest {
	@MockitoBean
	LocationIndex locationIndex;
	@MockitoBean
	VacationProviders.HotelsProvider hotels;
	@Autowired
	MockMvc mvc;
	@Autowired
	ObjectMapper mapper;

	@Test
	void annotatesBothStreamedAndFinalResultsWithoutSendingBalancesToHotelProvider() throws Exception {
		var hotel = new VacationPlanModels.HotelOption("Hyatt Regency Boston", 200, "USD", 4.5, "Boston", null, "hotel",
				null, "https://example.org", null, true, null, 200);
		when(hotels.searchHotels(any(), any(), anyInt()))
				.thenReturn(new VacationPlanModels.HotelOptions(List.of(hotel)));
		String payload = payload(
				"{\"memberships\":[\"hyatt\"],\"pointsBalances\":[{\"program\":\"chase\",\"points\":50000}]}");
		var stream = mvc.perform(post("/api/trips/stream").contentType(MediaType.APPLICATION_JSON).content(payload))
				.andExpect(request().asyncStarted()).andReturn();
		var response = mvc.perform(asyncDispatch(stream)).andExpect(status().isOk()).andReturn().getResponse();
		var events = response.getContentAsString().lines().map(line -> {
			try {
				return mapper.readTree(line);
			} catch (Exception ex) {
				throw new IllegalStateException(ex);
			}
		}).toList();
		var stays = events.stream().filter(e -> "stays".equals(e.path("type").asText())).findFirst().orElseThrow();
		var complete = events.getLast().path("value");
		assertThat(stays.path("value").path("items").get(0).path("loyaltyHints").toString()).contains("World of Hyatt",
				"Chase Ultimate Rewards");
		assertThat(complete.path("hotels").get(0).path("loyaltyHints"))
				.isEqualTo(stays.path("value").path("items").get(0).path("loyaltyHints"));
		assertThat(response.getContentAsString()).doesNotContain("50000");
		verify(hotels).searchHotels(argThat(req -> !req.toString().contains("50000")), any(), anyInt());
	}

	@Test
	void rejectsMalformedAndFractionalBalancesBeforePlanning() throws Exception {
		for (String loyalty : List.of("{\"memberships\":[\"unknown\"],\"pointsBalances\":[]}",
				"{\"memberships\":[],\"pointsBalances\":[{\"program\":\"amex\",\"points\":0.5}]}",
				"{\"memberships\":[],\"pointsBalances\":[{\"program\":\"amex\",\"points\":-1}]}",
				"{\"memberships\":[null],\"pointsBalances\":[]}")) {
			mvc.perform(post("/api/trips").contentType(MediaType.APPLICATION_JSON).content(payload(loyalty)))
					.andExpect(status().isBadRequest())
					.andExpect(jsonPath("$.validationErrors[0].field").value("loyalty"));
		}
		verifyNoInteractions(hotels);
	}

	private static String payload(String loyalty) {
		var start = LocalDate.now().plusDays(10);
		return """
				{"destination":"Boston","startDate":"%s","endDate":"%s","adults":1,"children":0,"childrenAges":[],
				"currency":"USD","searchFlights":false,"searchStay":true,"searchAttractions":false,"loyalty":%s}
				""".formatted(start, start.plusDays(2), loyalty);
	}
}
