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

import com.shauli.vacationplanner.location.LocationFixtures;
import com.shauli.vacationplanner.location.LocationIndex;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Full application context against a fixture index built offline.
 */
@SpringBootTest(properties = {"embabel.vacation.providers.mode=stub"})
@AutoConfigureMockMvc
class LocationSuggestionsIntegrationTest {

	@Autowired
	MockMvc mvc;
	@TestBean(methodName = "offlineLocationIndex")
	LocationIndex locationIndex;

	static LocationIndex offlineLocationIndex() throws Exception {
		Path directory = Files.createTempDirectory(Files.createDirectories(Path.of("target")), "location-index-it");
		return LocationFixtures.readyIndex(directory);
	}

	@Test
	void servesOriginAndDestinationSuggestionsFromLocalIndexWithoutDownloads() throws Exception {
		mvc.perform(get("/api/location-suggestions").param("query", "JFK").param("type", "origin"))
				.andExpect(status().isOk()).andExpect(jsonPath("$[0].value").value("JFK"))
				.andExpect(jsonPath("$[0].label")
						.value("John F Kennedy International Airport (JFK), New York, United States"));
		mvc.perform(get("/api/location-suggestions").param("query", "zur").param("type", "destination"))
				.andExpect(status().isOk()).andExpect(jsonPath("$[0].value").value("Zürich, Switzerland"))
				.andExpect(jsonPath("$[0].label").value("Zürich, Switzerland"));
		mvc.perform(get("/api/location-suggestions").param("query", "jfk").param("type", "destination"))
				.andExpect(status().isOk()).andExpect(content().json("[]"));
		mvc.perform(get("/api/location-suggestions").param("query", "paris").param("type", "elsewhere"))
				.andExpect(status().isBadRequest());
	}
}