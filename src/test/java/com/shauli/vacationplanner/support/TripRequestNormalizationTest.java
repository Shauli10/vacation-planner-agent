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
package com.shauli.vacationplanner.support;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class TripRequestNormalizationTest {

	@Test
	void treatsModelNullStringsAsMissingValues() {
		var extracted = new TripRequestParser.ExtractedTripRequest("null", "null", null, null, 0, "null", null, null,
				"null", List.of("warm"), List.of());
		var request = TripRequestParser.toTripRequest(extracted, "USD");
		assertThat(request.origin()).isNull();
		assertThat(request.destination()).isNull();
		assertThat(request.travelerProfile()).isNull();
		assertThat(request.currency()).isEqualTo("USD");
		assertThat(request.preferences()).containsExactly("warm");
	}

	@Test
	void appliesBudgetAndCurrencyDefaultsOnlyWhenMissing() {
		var extracted = new TripRequestParser.ExtractedTripRequest(null, null, null, null, 0, null, null, 10000.0, null,
				List.of(), List.of());
		var request = TripRequestParser.toTripRequest(extracted, "EUR");
		assertThat(request.budgetMin()).isEqualTo(8000);
		assertThat(request.budgetMax()).isEqualTo(10000);
		assertThat(request.currency()).isEqualTo("EUR");
	}

	@Test
	void preservesExplicitBudgetMinimumAndCurrency() {
		var extracted = new TripRequestParser.ExtractedTripRequest(null, null, null, null, 0, null, 0.0, 10000.0, "USD",
				List.of(), List.of());
		var request = TripRequestParser.toTripRequest(extracted, "EUR");
		assertThat(request.budgetMin()).isZero();
		assertThat(request.budgetMax()).isEqualTo(10000);
		assertThat(request.currency()).isEqualTo("USD");
	}
}
