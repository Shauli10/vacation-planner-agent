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
import com.shauli.vacationplanner.model.VacationPlanModels.FlightOptions;
import com.shauli.vacationplanner.model.VacationPlanModels.TripRequest;
import com.shauli.vacationplanner.provider.VacationProviders.FlightsProvider;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "embabel.vacation.providers.mode=stub")
@AutoConfigureMockMvc
class FlexibleFlightFlowTest {
	@MockitoBean
	LocationIndex locationIndex;
	@MockitoBean
	FlightsProvider flightsProvider;
	@Autowired
	MockMvc mvc;
	@Autowired
	ObjectMapper mapper;

	@Test
	void passesRequestedDateRangesThroughControllerAndAgent() throws Exception {
		when(flightsProvider.searchFlights(any(), any(), anyInt())).thenReturn(new FlightOptions(List.of()));
		var start = LocalDate.now().plusDays(10);
		var form = new TripController.FormRequest("New York City", "Paris", start, start.plusDays(5), 1, 0, List.of(),
				null, "USD", "", false, true, false, false, 2, 1, 0, 2);
		mvc.perform(post("/api/trips").contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(form)))
				.andExpect(status().isOk());
		var request = ArgumentCaptor.forClass(TripRequest.class);
		verify(flightsProvider).searchFlights(request.capture(), any(), anyInt());
		assertThat(request.getValue().departureDaysBefore()).isEqualTo(2);
		assertThat(request.getValue().departureDaysAfter()).isEqualTo(1);
		assertThat(request.getValue().returnDaysBefore()).isZero();
		assertThat(request.getValue().returnDaysAfter()).isEqualTo(2);
	}
}
