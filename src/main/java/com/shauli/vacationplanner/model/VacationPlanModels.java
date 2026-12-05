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
package com.shauli.vacationplanner.model;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;

public final class VacationPlanModels {

	private VacationPlanModels() {
	}

	public record TripRequest(@JsonPropertyDescription("Travel origin city or airport") String origin,
			@JsonPropertyDescription("Travel destination city or airport") String destination,
			@JsonPropertyDescription("Trip start date") LocalDate startDate,
			@JsonPropertyDescription("Trip end date") LocalDate endDate,
			@JsonPropertyDescription("Number of travelers") int travelers,
			@JsonPropertyDescription("Traveler profile, such as solo, couple, family") String travelerProfile,
			@JsonPropertyDescription("Minimum target budget") double budgetMin,
			@JsonPropertyDescription("Maximum target budget") double budgetMax,
			@JsonPropertyDescription("Currency code") String currency,
			@JsonPropertyDescription("Trip preferences") List<String> preferences,
			@JsonPropertyDescription("Trip constraints") List<String> constraints,
			@JsonPropertyDescription("Number of adults, if known") Integer adults,
			@JsonPropertyDescription("Number of children, if known") Integer children,
			@JsonPropertyDescription("Ages of children, if stated") List<Integer> childrenAges, boolean searchFlights,
			boolean searchStay, boolean searchAttractions, int departureDaysBefore, int departureDaysAfter,
			int returnDaysBefore, int returnDaysAfter) {
		public TripRequest(String origin, String destination, LocalDate startDate, LocalDate endDate, int travelers,
				String travelerProfile, double budgetMin, double budgetMax, String currency, List<String> preferences,
				List<String> constraints, Integer adults, Integer children, List<Integer> childrenAges,
				boolean searchFlights, boolean searchStay, boolean searchAttractions) {
			this(origin, destination, startDate, endDate, travelers, travelerProfile, budgetMin, budgetMax, currency,
					preferences, constraints, adults, children, childrenAges, searchFlights, searchStay,
					searchAttractions, 0, 0, 0, 0);
		}
		public TripRequest(String origin, String destination, LocalDate startDate, LocalDate endDate, int travelers,
				String travelerProfile, double budgetMin, double budgetMax, String currency, List<String> preferences,
				List<String> constraints, Integer adults, Integer children, List<Integer> childrenAges) {
			this(origin, destination, startDate, endDate, travelers, travelerProfile, budgetMin, budgetMax, currency,
					preferences, constraints, adults, children, childrenAges, true, true, true);
		}
		public TripRequest(String origin, String destination, LocalDate startDate, LocalDate endDate, int travelers,
				String travelerProfile, double budgetMin, double budgetMax, String currency, List<String> preferences,
				List<String> constraints) {
			this(origin, destination, startDate, endDate, travelers, travelerProfile, budgetMin, budgetMax, currency,
					preferences, constraints, null, null, List.of());
		}
	}

	public record TripRequestValidationResult(boolean valid, TripRequest normalizedRequest, List<String> missingFields,
			List<String> warnings) {
	}

	public record DestinationOption(String name, String country, String reason, double estimatedDailyCost,
			List<String> sourceUrls) {
		public DestinationOption(String name, String country, String reason, double estimatedDailyCost) {
			this(name, country, reason, estimatedDailyCost, List.of());
		}
	}

	public record DestinationOptions(List<DestinationOption> items, List<String> warnings) {
		public DestinationOptions(List<DestinationOption> items) {
			this(items, List.of());
		}
	}

	public record SelectedDestination(DestinationOption destination) {
	}

	public record FlightOption(String carrier, double price, String currency, String departure, String arrival,
			int stops, String bookingUrl, String priceBasis, Instant observedAt, LocalDate outboundDate,
			LocalDate returnDate) {
		public FlightOption(String carrier, double price, String currency, String departure, String arrival, int stops,
				String bookingUrl, String priceBasis, Instant observedAt) {
			this(carrier, price, currency, departure, arrival, stops, bookingUrl, priceBasis, observedAt, null, null);
		}
		public FlightOption(String carrier, double price, String currency, String departure, String arrival, int stops,
				String bookingUrl) {
			this(carrier, price, currency, departure, arrival, stops, bookingUrl, "per traveler sample", null);
		}
	}

	public record FlightOptions(List<FlightOption> items, List<String> warnings) {
		public FlightOptions(List<FlightOption> items) {
			this(items, List.of());
		}
	}

	public record HotelOption(String name, double nightlyRate, String currency, double rating, String locationSummary,
			String bookingUrl, String propertyType, Double totalStayPrice, String sourceUrl, Instant observedAt,
			boolean locationUnverified, Double distanceFromDestinationKm, Integer reviews, List<String> loyaltyHints) {
		public HotelOption(String name, double nightlyRate, String currency, double rating, String locationSummary,
				String bookingUrl, String propertyType, Double totalStayPrice, String sourceUrl, Instant observedAt,
				boolean locationUnverified, Double distanceFromDestinationKm, Integer reviews) {
			this(name, nightlyRate, currency, rating, locationSummary, bookingUrl, propertyType, totalStayPrice,
					sourceUrl, observedAt, locationUnverified, distanceFromDestinationKm, reviews, List.of());
		}
		public HotelOption(String name, double nightlyRate, String currency, double rating, String locationSummary,
				String bookingUrl, String propertyType, Double totalStayPrice, String sourceUrl, Instant observedAt,
				boolean locationUnverified, Double distanceFromDestinationKm) {
			this(name, nightlyRate, currency, rating, locationSummary, bookingUrl, propertyType, totalStayPrice,
					sourceUrl, observedAt, locationUnverified, distanceFromDestinationKm, null);
		}
		public HotelOption(String name, double nightlyRate, String currency, double rating, String locationSummary,
				String bookingUrl, String propertyType, Double totalStayPrice, String sourceUrl, Instant observedAt,
				boolean locationUnverified) {
			this(name, nightlyRate, currency, rating, locationSummary, bookingUrl, propertyType, totalStayPrice,
					sourceUrl, observedAt, locationUnverified, null);
		}

		public HotelOption(String name, double nightlyRate, String currency, double rating, String locationSummary,
				String bookingUrl, String propertyType, Double totalStayPrice, String sourceUrl, Instant observedAt) {
			this(name, nightlyRate, currency, rating, locationSummary, bookingUrl, propertyType, totalStayPrice,
					sourceUrl, observedAt, false);
		}

		public HotelOption(String name, double nightlyRate, String currency, double rating, String locationSummary,
				String bookingUrl) {
			this(name, nightlyRate, currency, rating, locationSummary, bookingUrl, "sample", null, null, null);
		}
	}

	public record HotelOptions(List<HotelOption> items, List<String> warnings) {
		public HotelOptions(List<HotelOption> items) {
			this(items, List.of());
		}

	}

	public record PointsBalance(String program, java.math.BigDecimal points) {
	}

	public record LoyaltyPreferences(List<String> memberships, List<PointsBalance> pointsBalances) {
	}

	public record AttractionOption(String name, String category, double priceEstimate, double durationHours,
			String sourceUrl, Double rating, Integer reviews, String description, String imageUrl) {
		public AttractionOption(String name, String category, double priceEstimate, double durationHours,
				String sourceUrl) {
			this(name, category, priceEstimate, durationHours, sourceUrl, null, null, null, null);
		}
	}

	public record AttractionOptions(List<AttractionOption> items, List<String> warnings) {
		public AttractionOptions(List<AttractionOption> items) {
			this(items, List.of());
		}
	}

	public record RestaurantOption(String name, String category, String address, String sourceUrl, Double rating,
			Integer reviews) {
	}

	public record RestaurantOptions(List<RestaurantOption> items, List<String> warnings) {
	}

	public record DailyPlan(LocalDate date, List<AttractionOption> activities, String notes, RestaurantOption lunch,
			RestaurantOption dinner) {
		public DailyPlan(LocalDate date, List<AttractionOption> activities, String notes) {
			this(date, activities, notes, null, null);
		}
	}

	public record DailyItinerary(List<DailyPlan> days, List<String> warnings) {
		public DailyItinerary(List<DailyPlan> days) {
			this(days, List.of());
		}
	}

	public record BudgetBreakdown(double flights, double lodging, double activities, double food, double transport,
			double buffer, double total, String currency) {
	}

	public record ValidationError(String field, String message) {
	}

	public record TripPlan(String requestSummary, List<DestinationOption> destinationOptions,
			DestinationOption selectedDestination, List<FlightOption> flights, List<HotelOption> hotels,
			List<DailyPlan> dailyPlans, BudgetBreakdown budget, List<String> assumptions, List<String> warnings,
			Instant generatedAt, String status, List<ValidationError> validationErrors,
			List<AttractionOption> attractions) {
		public TripPlan(String requestSummary, List<DestinationOption> destinationOptions,
				DestinationOption selectedDestination, List<FlightOption> flights, List<HotelOption> hotels,
				List<DailyPlan> dailyPlans, BudgetBreakdown budget, List<String> assumptions, List<String> warnings,
				Instant generatedAt, String status, List<ValidationError> validationErrors) {
			this(requestSummary, destinationOptions, selectedDestination, flights, hotels, dailyPlans, budget,
					assumptions, warnings, generatedAt, status, validationErrors,
					dailyPlans == null
							? List.of()
							: dailyPlans.stream().flatMap(day -> day.activities().stream()).distinct().toList());
		}

		public TripPlan(String requestSummary, List<DestinationOption> destinationOptions,
				DestinationOption selectedDestination, List<FlightOption> flights, List<HotelOption> hotels,
				List<DailyPlan> dailyPlans, BudgetBreakdown budget, List<String> assumptions, List<String> warnings,
				Instant generatedAt) {
			this(requestSummary, destinationOptions, selectedDestination, flights, hotels, dailyPlans, budget,
					assumptions, warnings, generatedAt, "COMPLETED", List.of());
		}
	}
}
