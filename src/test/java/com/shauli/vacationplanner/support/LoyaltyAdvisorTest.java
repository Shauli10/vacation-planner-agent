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

import java.math.BigDecimal;
import java.util.List;

import com.shauli.vacationplanner.model.VacationPlanModels;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LoyaltyAdvisorTest {
	@Test
	void annotatesRecognizedProgramsWithoutReorderingOrValuingPoints() {
		var hotels = new VacationPlanModels.HotelOptions(List.of(hotel("Hyatt Regency Boston"),
				hotel("Marriott Boston"), hotel("Hilton Boston"), hotel("A hotel near Hyatt")), List.of("Existing"));
		var input = new VacationPlanModels.LoyaltyPreferences(List.of("hyatt", "marriott"),
				List.of(points("amex", "50000"), points("chase", "25000")));
		var result = LoyaltyAdvisor.annotate(hotels, input);
		assertThat(result.items()).extracting(VacationPlanModels.HotelOption::name)
				.containsExactly("Hyatt Regency Boston", "Marriott Boston", "Hilton Boston", "A hotel near Hyatt");
		assertThat(result.items().get(0).loyaltyHints()).anyMatch(s -> s.contains("World of Hyatt membership"));
		assertThat(result.items().get(0).loyaltyHints()).anyMatch(s -> s.contains("Chase Ultimate Rewards"));
		assertThat(result.items().get(0).loyaltyHints()).noneMatch(s -> s.contains("Amex"));
		assertThat(result.items().get(1).loyaltyHints()).hasSize(3);
		assertThat(result.items().get(2).loyaltyHints()).singleElement().asString().contains("Amex");
		assertThat(result.items().get(3).loyaltyHints()).isEmpty();
		assertThat(result.warnings()).anyMatch(s -> s.contains("award availability"));
		assertThat(result.items().get(0).nightlyRate()).isEqualTo(120);
	}

	@Test
	void validatesInputsAndIgnoresZeroBalances() {
		assertThat(LoyaltyAdvisor.valid(null)).isTrue();
		assertThat(LoyaltyAdvisor
				.valid(new VacationPlanModels.LoyaltyPreferences(List.of("hyatt"), List.of(points("amex", "0")))))
				.isTrue();
		assertThat(LoyaltyAdvisor
				.valid(new VacationPlanModels.LoyaltyPreferences(List.of(), List.of(points("chase", "100.0")))))
				.isTrue();
		assertThat(LoyaltyAdvisor.valid(new VacationPlanModels.LoyaltyPreferences(List.of("unknown"), List.of())))
				.isFalse();
		assertThat(
				LoyaltyAdvisor.valid(new VacationPlanModels.LoyaltyPreferences(List.of("hyatt", "hyatt"), List.of())))
				.isFalse();
		assertThat(LoyaltyAdvisor
				.valid(new VacationPlanModels.LoyaltyPreferences(List.of(), List.of(points("amex", "0.5"))))).isFalse();
		assertThat(LoyaltyAdvisor
				.valid(new VacationPlanModels.LoyaltyPreferences(List.of(), List.of(points("chase", "1000000001")))))
				.isFalse();
		assertThat(LoyaltyAdvisor
				.annotate(new VacationPlanModels.HotelOptions(List.of(hotel("Marriott")), List.of()),
						new VacationPlanModels.LoyaltyPreferences(List.of(), List.of(points("amex", "0"))))
				.items().getFirst().loyaltyHints()).isEmpty();
	}

	private static VacationPlanModels.PointsBalance points(String program, String count) {
		return new VacationPlanModels.PointsBalance(program, new BigDecimal(count));
	}

	private static VacationPlanModels.HotelOption hotel(String name) {
		return new VacationPlanModels.HotelOption(name, 120, "USD", 4.5, "City", null, "hotel", null,
				"https://example.org", null, true, null, 150);
	}
}
