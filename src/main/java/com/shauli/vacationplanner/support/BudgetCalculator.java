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

import com.shauli.vacationplanner.VacationPlannerProperties;
import com.shauli.vacationplanner.model.VacationPlanModels;
import org.springframework.stereotype.Component;

import java.time.temporal.ChronoUnit;

@Component
public class BudgetCalculator {

	private final VacationPlannerProperties properties;

	public BudgetCalculator(VacationPlannerProperties properties) {
		this.properties = properties;
	}

	public VacationPlanModels.BudgetBreakdown calculate(VacationPlanModels.TripRequest request,
			VacationPlanModels.FlightOptions flightOptions, VacationPlanModels.HotelOptions hotelOptions,
			VacationPlanModels.DailyItinerary itinerary) {
		int days = estimateDays(request);
		int travelers = Math.max(1, request.travelers());

		double flights = flightOptions.items().stream()
				.filter(flight -> "per traveler sample".equals(flight.priceBasis()))
				.mapToDouble(VacationPlanModels.FlightOption::price).min().orElse(0.0) * travelers;
		int nights = request.startDate() == null || request.endDate() == null
				? 0
				: (int) Math.max(0, ChronoUnit.DAYS.between(request.startDate(), request.endDate()));
		double lodging = hotelOptions.items().stream().filter(hotel -> !hotel.locationUnverified())
				.mapToDouble(hotel -> hotel.totalStayPrice() != null
						? hotel.totalStayPrice()
						: hotel.nightlyRate() > 0 ? hotel.nightlyRate() * nights : Double.NaN)
				.filter(Double::isFinite).min().orElse(0.0);
		double activities = itinerary.days().stream().flatMap(day -> day.activities().stream())
				.mapToDouble(VacationPlanModels.AttractionOption::priceEstimate).sum();

		double food = days * travelers * 45.0;
		double transport = days * travelers * 20.0;
		double subtotal = flights + lodging + activities + food + transport;
		double buffer = subtotal * (properties.getBudgetBufferPercent() / 100.0);

		return new VacationPlanModels.BudgetBreakdown(round2(flights), round2(lodging), round2(activities),
				round2(food), round2(transport), round2(buffer), round2(subtotal + buffer), request.currency());
	}

	private static int estimateDays(VacationPlanModels.TripRequest request) {
		if (request.startDate() == null || request.endDate() == null) {
			return 3;
		}
		long days = ChronoUnit.DAYS.between(request.startDate(), request.endDate()) + 1;
		return (int) Math.max(1, days);
	}

	private static double round2(double value) {
		return Math.round(value * 100.0) / 100.0;
	}
}
