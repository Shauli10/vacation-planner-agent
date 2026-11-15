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
package com.shauli.vacationplanner;

import com.embabel.agent.domain.io.UserInput;
import com.shauli.vacationplanner.model.VacationPlanModels;
import com.shauli.vacationplanner.provider.stub.StubAttractionsProvider;
import com.shauli.vacationplanner.provider.stub.StubDestinationInsightProvider;
import com.shauli.vacationplanner.provider.stub.StubFlightsProvider;
import com.shauli.vacationplanner.provider.stub.StubHotelsProvider;
import com.shauli.vacationplanner.support.BudgetCalculator;
import com.shauli.vacationplanner.support.ItineraryBuilder;
import com.shauli.vacationplanner.support.TripRequestParser;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class VacationPlannerAgentTest {

    private VacationPlannerAgent agent;

    @BeforeEach
    void setUp() {
        var properties = new VacationPlannerProperties();
        properties.setDefaultCurrency("USD");
        properties.setMaxAttractionsPerDay(2);
        properties.setMaxFlightOptions(3);
        properties.setMaxHotelOptions(3);
        properties.setBudgetBufferPercent(10);

        agent = new VacationPlannerAgent(
                properties,
                new TripRequestParser(properties),
                new StubDestinationInsightProvider(),
                new StubFlightsProvider(),
                new StubHotelsProvider(),
                new StubAttractionsProvider(),
                new ItineraryBuilder(properties),
                new BudgetCalculator(properties)
        );
    }

    @Test
    void extractTripRequest_parsesStructuredFields() {
        var request = agent.extractTripRequest(new UserInput(
                "Plan a trip from New York to Lisbon from 2026-12-10 to 2026-12-14 for 2 travelers with $3000 budget. We like food and museums."
        ));

        assertThat(request.origin()).isEqualTo("New York");
        assertThat(request.destination()).isEqualTo("Lisbon");
        assertThat(request.startDate()).isEqualTo(LocalDate.of(2026, 12, 10));
        assertThat(request.endDate()).isEqualTo(LocalDate.of(2026, 12, 14));
        assertThat(request.travelers()).isEqualTo(2);
        assertThat(request.budgetMax()).isEqualTo(3000.0);
        assertThat(request.preferences()).contains("food", "museum");
    }

    @Test
    void buildDailyPlans_respectsMaxAttractionsPerDay() {
        var request = new VacationPlanModels.TripRequest(
                "New York",
                "Lisbon",
                LocalDate.of(2026, 12, 10),
                LocalDate.of(2026, 12, 12),
                2,
                "couple",
                2000,
                3000,
                "USD",
                List.of("food"),
                List.of()
        );

        var validation = agent.validateTripRequest(request);
        var destinations = agent.resolveDestinationOptions(validation);
        var selected = agent.selectDestination(destinations);
        var attractions = agent.fetchAttractions(validation, selected);
        var itinerary = agent.buildDailyPlans(validation, attractions);

        assertThat(itinerary.days()).hasSize(3);
        assertThat(itinerary.days()).allSatisfy(day -> assertThat(day.activities()).hasSizeLessThanOrEqualTo(2));
    }

    @Test
    void composeTripPlan_returnsStructuredPlanForHappyPath() {
        var input = new UserInput("Plan a trip from Boston to Prague from 2026-11-01 to 2026-11-04 for 2 travelers with $2400 budget");

        var request = agent.extractTripRequest(input);
        var validation = agent.validateTripRequest(request);
        var destinations = agent.resolveDestinationOptions(validation);
        var selected = agent.selectDestination(destinations);
        var flights = agent.fetchFlightOptions(validation, selected);
        var hotels = agent.fetchHotelOptions(validation, selected);
        var attractions = agent.fetchAttractions(validation, selected);
        var itinerary = agent.buildDailyPlans(validation, attractions);
        var budget = agent.calculateBudget(validation, flights, hotels, itinerary);
        var plan = agent.composeTripPlan(input, validation, destinations, selected, flights, hotels, itinerary, budget);

        assertThat(plan.selectedDestination()).isNotNull();
        assertThat(plan.flights()).isNotEmpty();
        assertThat(plan.hotels()).isNotEmpty();
        assertThat(plan.dailyPlans()).isNotEmpty();
        assertThat(plan.budget().total()).isGreaterThan(0);
        assertThat(plan.warnings()).isEmpty();
    }

    @Test
    void composeTripPlan_returnsValidationWarningsWhenRequiredFieldsMissing() {
        var input = new UserInput("Need a fun vacation with museums and food");

        var request = agent.extractTripRequest(input);
        var validation = agent.validateTripRequest(request);
        var destinations = agent.resolveDestinationOptions(validation);
        var selected = agent.selectDestination(destinations);
        var flights = agent.fetchFlightOptions(validation, selected);
        var hotels = agent.fetchHotelOptions(validation, selected);
        var itinerary = agent.buildDailyPlans(validation, new VacationPlanModels.AttractionOptions(List.of()));
        var budget = agent.calculateBudget(validation, flights, hotels, itinerary);
        var plan = agent.composeTripPlan(input, validation, destinations, selected, flights, hotels, itinerary, budget);

        assertThat(validation.valid()).isFalse();
        assertThat(plan.warnings()).anySatisfy(w -> assertThat(w).contains("Missing required fields"));
        assertThat(plan.flights()).isEmpty();
        assertThat(plan.hotels()).isEmpty();
    }

    @Test
    void resolveDestinationOptions_suggestsDestinationsWhenInputHasNoDestination() {
        var request = new VacationPlanModels.TripRequest(
                "Toronto",
                null,
                LocalDate.of(2026, 10, 1),
                LocalDate.of(2026, 10, 4),
                2,
                "couple",
                1500,
                2200,
                "USD",
                List.of("food"),
                List.of()
        );

        var validation = agent.validateTripRequest(request);
        var destinations = agent.resolveDestinationOptions(validation);

        assertThat(destinations.items()).isNotEmpty();
        assertThat(destinations.items()).allSatisfy(option -> assertThat(option.name()).isNotBlank());
    }

    @Test
    void calculateBudget_appliesConfiguredBuffer() {
        var request = new VacationPlanModels.TripRequest(
                "Boston",
                "Prague",
                LocalDate.of(2026, 11, 1),
                LocalDate.of(2026, 11, 3),
                2,
                "couple",
                1800,
                2400,
                "USD",
                List.of(),
                List.of()
        );

        var validation = agent.validateTripRequest(request);
        var destinations = agent.resolveDestinationOptions(validation);
        var selected = agent.selectDestination(destinations);
        var flights = agent.fetchFlightOptions(validation, selected);
        var hotels = agent.fetchHotelOptions(validation, selected);
        var attractions = agent.fetchAttractions(validation, selected);
        var itinerary = agent.buildDailyPlans(validation, attractions);

        var budget = agent.calculateBudget(validation, flights, hotels, itinerary);

        double subtotal = budget.flights() + budget.lodging() + budget.activities() + budget.food() + budget.transport();
        assertThat(budget.buffer()).isEqualTo(Math.round(subtotal * 0.10 * 100.0) / 100.0);
        assertThat(budget.total()).isEqualTo(Math.round((subtotal + budget.buffer()) * 100.0) / 100.0);
    }

    @Test
    void tripPlan_serializesToExpectedJsonShape() throws Exception {
        var input = new UserInput("Plan a trip from Boston to Prague from 2026-11-01 to 2026-11-04 for 2 travelers with $2400 budget");

        var request = agent.extractTripRequest(input);
        var validation = agent.validateTripRequest(request);
        var destinations = agent.resolveDestinationOptions(validation);
        var selected = agent.selectDestination(destinations);
        var flights = agent.fetchFlightOptions(validation, selected);
        var hotels = agent.fetchHotelOptions(validation, selected);
        var attractions = agent.fetchAttractions(validation, selected);
        var itinerary = agent.buildDailyPlans(validation, attractions);
        var budget = agent.calculateBudget(validation, flights, hotels, itinerary);
        var plan = agent.composeTripPlan(input, validation, destinations, selected, flights, hotels, itinerary, budget);

        String json = new ObjectMapper().findAndRegisterModules().writeValueAsString(plan);

        assertThat(json).contains("requestSummary");
        assertThat(json).contains("destinationOptions");
        assertThat(json).contains("selectedDestination");
        assertThat(json).contains("flights");
        assertThat(json).contains("hotels");
        assertThat(json).contains("dailyPlans");
        assertThat(json).contains("budget");
        assertThat(json).contains("assumptions");
        assertThat(json).contains("warnings");
        assertThat(json).contains("generatedAt");
    }
}

