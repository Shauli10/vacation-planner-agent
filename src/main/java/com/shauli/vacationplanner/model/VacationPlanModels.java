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

import com.fasterxml.jackson.annotation.JsonPropertyDescription;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public final class VacationPlanModels {

    private VacationPlanModels() {
    }

    public record TripRequest(
            @JsonPropertyDescription("Travel origin city or airport") String origin,
            @JsonPropertyDescription("Travel destination city or airport") String destination,
            @JsonPropertyDescription("Trip start date") LocalDate startDate,
            @JsonPropertyDescription("Trip end date") LocalDate endDate,
            @JsonPropertyDescription("Number of travelers") int travelers,
            @JsonPropertyDescription("Traveler profile, such as solo, couple, family") String travelerProfile,
            @JsonPropertyDescription("Minimum target budget") double budgetMin,
            @JsonPropertyDescription("Maximum target budget") double budgetMax,
            @JsonPropertyDescription("Currency code") String currency,
            @JsonPropertyDescription("Trip preferences") List<String> preferences,
            @JsonPropertyDescription("Trip constraints") List<String> constraints
    ) {
    }

    public record TripRequestValidationResult(
            boolean valid,
            TripRequest normalizedRequest,
            List<String> missingFields,
            List<String> warnings
    ) {
    }

    public record DestinationOption(
            String name,
            String country,
            String reason,
            double estimatedDailyCost
    ) {
    }

    public record DestinationOptions(List<DestinationOption> items) {
    }

    public record SelectedDestination(DestinationOption destination) {
    }

    public record FlightOption(
            String carrier,
            double price,
            String currency,
            String departure,
            String arrival,
            int stops,
            String bookingUrl
    ) {
    }

    public record FlightOptions(List<FlightOption> items) {
    }

    public record HotelOption(
            String name,
            double nightlyRate,
            String currency,
            double rating,
            String locationSummary,
            String bookingUrl
    ) {
    }

    public record HotelOptions(List<HotelOption> items) {
    }

    public record AttractionOption(
            String name,
            String category,
            double priceEstimate,
            double durationHours,
            String sourceUrl
    ) {
    }

    public record AttractionOptions(List<AttractionOption> items) {
    }

    public record DailyPlan(
            LocalDate date,
            List<AttractionOption> activities,
            String notes
    ) {
    }

    public record DailyItinerary(List<DailyPlan> days) {
    }

    public record BudgetBreakdown(
            double flights,
            double lodging,
            double activities,
            double food,
            double transport,
            double buffer,
            double total,
            String currency
    ) {
    }

    public record TripPlan(
            String requestSummary,
            List<DestinationOption> destinationOptions,
            DestinationOption selectedDestination,
            List<FlightOption> flights,
            List<HotelOption> hotels,
            List<DailyPlan> dailyPlans,
            BudgetBreakdown budget,
            List<String> assumptions,
            List<String> warnings,
            Instant generatedAt
    ) {
    }
}

