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

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.shauli.vacationplanner.model.VacationPlanModels;

public final class LoyaltyAdvisor {
	private static final Set<String> MEMBERSHIPS = Set.of("hyatt", "marriott", "hilton");
	private static final Set<String> POINT_PROGRAMS = Set.of("amex", "chase");
	private static final Map<String, String> LABELS = Map.of("hyatt", "World of Hyatt", "marriott", "Marriott Bonvoy",
			"hilton", "Hilton Honors", "amex", "Amex Membership Rewards", "chase", "Chase Ultimate Rewards");
	// U.S. programs only: https://frequentmiler.com/amex-transfer-partners/
	// and https://frequentmiler.com/chase-transfer-partners/; verify issuer lists
	// when updating.
	private static final Map<String, Set<String>> TRANSFERS = Map.of("amex", Set.of("marriott", "hilton"), "chase",
			Set.of("hyatt", "marriott"));
	private static final Map<String, List<String>> BRAND_PREFIXES = Map.of("hyatt",
			List.of("hyatt", "park hyatt", "grand hyatt", "andaz", "alila"), "marriott",
			List.of("marriott", "courtyard by marriott", "residence inn by marriott", "fairfield by marriott",
					"springhill suites by marriott", "sheraton", "westin"),
			"hilton", List.of("hilton", "hilton garden inn", "hampton by hilton", "hampton inn", "doubletree by hilton",
					"embassy suites by hilton"));

	private LoyaltyAdvisor() {
	}

	public static boolean valid(VacationPlanModels.LoyaltyPreferences preferences) {
		if (preferences == null) {
			return true;
		}
		var memberships = preferences.memberships();
		var balances = preferences.pointsBalances();
		return (memberships == null
				|| memberships.size() <= MEMBERSHIPS.size()
						&& memberships.stream().allMatch(value -> value != null
								&& MEMBERSHIPS.contains(value))
						&& memberships.stream().distinct().count() == memberships.size())
				&& (balances == null
						|| balances.size() <= POINT_PROGRAMS.size()
								&& balances.stream()
										.allMatch(balance -> balance != null && balance.program() != null
												&& POINT_PROGRAMS.contains(balance.program())
												&& balance.points() != null && balance.points().signum() >= 0
												&& balance.points().stripTrailingZeros().scale() <= 0
												&& balance.points()
														.compareTo(java.math.BigDecimal.valueOf(1_000_000_000L)) <= 0)
								&& balances.stream().map(VacationPlanModels.PointsBalance::program).distinct()
										.count() == balances.size());
	}

	public static VacationPlanModels.HotelOptions annotate(VacationPlanModels.HotelOptions result,
			VacationPlanModels.LoyaltyPreferences preferences) {
		if (preferences == null || !valid(preferences)) {
			if (preferences != null) {
				throw new IllegalArgumentException("Invalid loyalty preferences");
			}
			return result;
		}
		var memberships = preferences.memberships() == null ? List.<String>of() : preferences.memberships();
		var balances = preferences.pointsBalances() == null
				? List.<VacationPlanModels.PointsBalance>of()
				: preferences.pointsBalances();
		if (memberships.isEmpty() && balances.isEmpty()) {
			return result;
		}
		var annotated = result.items().stream().map(hotel -> {
			var hints = new ArrayList<String>();
			String name = hotel.name() == null ? "" : hotel.name().strip().toLowerCase(Locale.ROOT);
			BRAND_PREFIXES.forEach((program, brands) -> {
				if (brands.stream().noneMatch(brand -> name.equals(brand) || name.startsWith(brand + " "))) {
					return;
				}
				if (memberships.contains(program)) {
					hints.add("Possible " + LABELS.get(program) + " membership match based on the property name.");
				}
				for (var balance : balances) {
					if (balance.points().signum() > 0 && TRANSFERS.get(balance.program()).contains(program)) {
						hints.add(LABELS.get(balance.program()) + " may transfer to " + LABELS.get(program)
								+ "; confirm eligibility and current terms.");
					}
				}
			});
			return new VacationPlanModels.HotelOption(hotel.name(), hotel.nightlyRate(), hotel.currency(),
					hotel.rating(), hotel.locationSummary(), hotel.bookingUrl(), hotel.propertyType(),
					hotel.totalStayPrice(), hotel.sourceUrl(), hotel.observedAt(), hotel.locationUnverified(),
					hotel.distanceFromDestinationKm(), hotel.reviews(), List.copyOf(hints));
		}).toList();
		var warnings = new ArrayList<>(result.warnings());
		warnings.add("Loyalty matches are inferred from property names and can be wrong or incomplete. U.S. transfer "
				+ "partnerships and card eligibility can change; confirm participation, transfer terms, rates and award "
				+ "availability directly. Points are not valued, deducted, combined or checked against award prices.");
		return new VacationPlanModels.HotelOptions(annotated, warnings);
	}
}
