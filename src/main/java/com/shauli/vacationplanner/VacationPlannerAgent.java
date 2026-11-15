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

import com.embabel.agent.api.annotation.AchievesGoal;
import com.embabel.agent.api.annotation.Action;
import com.embabel.agent.api.annotation.Agent;
import com.embabel.agent.domain.io.UserInput;
import com.shauli.vacationplanner.model.VacationPlanModels;
import com.shauli.vacationplanner.provider.VacationProviders;
import com.shauli.vacationplanner.support.BudgetCalculator;
import com.shauli.vacationplanner.support.ItineraryBuilder;
import com.shauli.vacationplanner.support.TripRequestParser;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Agent(description = "Create a structured JSON vacation plan from user constraints using structured travel providers")
public class VacationPlannerAgent {

    private final VacationPlannerProperties properties;
    private final TripRequestParser requestParser;
    private final VacationProviders.DestinationInsightProvider destinationProvider;
    private final VacationProviders.FlightsProvider flightsProvider;
    private final VacationProviders.HotelsProvider hotelsProvider;
    private final VacationProviders.AttractionsProvider attractionsProvider;
    private final ItineraryBuilder itineraryBuilder;
    private final BudgetCalculator budgetCalculator;

    public VacationPlannerAgent(
            VacationPlannerProperties properties,
            TripRequestParser requestParser,
            VacationProviders.DestinationInsightProvider destinationProvider,
            VacationProviders.FlightsProvider flightsProvider,
            VacationProviders.HotelsProvider hotelsProvider,
            VacationProviders.AttractionsProvider attractionsProvider,
            ItineraryBuilder itineraryBuilder,
            BudgetCalculator budgetCalculator
    ) {
        this.properties = properties;
        this.requestParser = requestParser;
        this.destinationProvider = destinationProvider;
        this.flightsProvider = flightsProvider;
        this.hotelsProvider = hotelsProvider;
        this.attractionsProvider = attractionsProvider;
        this.itineraryBuilder = itineraryBuilder;
        this.budgetCalculator = budgetCalculator;
    }

    @Action
    public VacationPlanModels.TripRequest extractTripRequest(UserInput userInput) {
        return requestParser.parse(userInput.getContent());
    }

    @Action
    public VacationPlanModels.TripRequestValidationResult validateTripRequest(VacationPlanModels.TripRequest request) {
        var missing = new ArrayList<String>();
        var warnings = new ArrayList<String>();

        if (isBlank(request.origin())) {
            missing.add("origin");
        }
        if (request.startDate() == null) {
            missing.add("startDate");
        }
        if (request.endDate() == null) {
            missing.add("endDate");
        }
        if (request.startDate() != null && request.endDate() != null && request.endDate().isBefore(request.startDate())) {
            missing.add("dateRange");
            warnings.add("endDate is earlier than startDate");
        }

        int normalizedTravelers = request.travelers() <= 0 ? 1 : request.travelers();
        if (request.travelers() <= 0) {
            warnings.add("travelers was missing/invalid; defaulted to 1");
        }

        String currency = isBlank(request.currency()) ? properties.getDefaultCurrency() : request.currency();
        if (request.budgetMax() <= 0) {
            warnings.add("budget was not provided; estimates use default assumptions");
        }

        var normalized = new VacationPlanModels.TripRequest(
                request.origin(),
                request.destination(),
                request.startDate(),
                request.endDate(),
                normalizedTravelers,
                isBlank(request.travelerProfile()) ? "solo" : request.travelerProfile(),
                Math.max(0, request.budgetMin()),
                Math.max(0, request.budgetMax()),
                currency,
                safeList(request.preferences()),
                safeList(request.constraints())
        );

        return new VacationPlanModels.TripRequestValidationResult(missing.isEmpty(), normalized, missing, warnings);
    }

    @Action
    public VacationPlanModels.DestinationOptions resolveDestinationOptions(VacationPlanModels.TripRequestValidationResult validation) {
        if (!validation.valid()) {
            return new VacationPlanModels.DestinationOptions(List.of());
        }
        return new VacationPlanModels.DestinationOptions(destinationProvider.suggestDestinations(validation.normalizedRequest()));
    }

    @Action
    public VacationPlanModels.SelectedDestination selectDestination(VacationPlanModels.DestinationOptions options) {
        if (options.items().isEmpty()) {
            return new VacationPlanModels.SelectedDestination(null);
        }
        return new VacationPlanModels.SelectedDestination(options.items().getFirst());
    }

    @Action
    public VacationPlanModels.FlightOptions fetchFlightOptions(
            VacationPlanModels.TripRequestValidationResult validation,
            VacationPlanModels.SelectedDestination selected
    ) {
        if (!validation.valid() || selected.destination() == null) {
            return new VacationPlanModels.FlightOptions(List.of());
        }
        return new VacationPlanModels.FlightOptions(flightsProvider.findFlights(
                validation.normalizedRequest(),
                selected.destination(),
                properties.getMaxFlightOptions()
        ));
    }

    @Action
    public VacationPlanModels.HotelOptions fetchHotelOptions(
            VacationPlanModels.TripRequestValidationResult validation,
            VacationPlanModels.SelectedDestination selected
    ) {
        if (!validation.valid() || selected.destination() == null) {
            return new VacationPlanModels.HotelOptions(List.of());
        }
        return new VacationPlanModels.HotelOptions(hotelsProvider.findHotels(
                validation.normalizedRequest(),
                selected.destination(),
                properties.getMaxHotelOptions()
        ));
    }

    @Action
    public VacationPlanModels.AttractionOptions fetchAttractions(
            VacationPlanModels.TripRequestValidationResult validation,
            VacationPlanModels.SelectedDestination selected
    ) {
        if (!validation.valid() || selected.destination() == null) {
            return new VacationPlanModels.AttractionOptions(List.of());
        }
        return new VacationPlanModels.AttractionOptions(attractionsProvider.findAttractions(
                validation.normalizedRequest(),
                selected.destination()
        ));
    }

    @Action
    public VacationPlanModels.DailyItinerary buildDailyPlans(
            VacationPlanModels.TripRequestValidationResult validation,
            VacationPlanModels.AttractionOptions attractions
    ) {
        if (!validation.valid()) {
            return new VacationPlanModels.DailyItinerary(List.of());
        }
        return itineraryBuilder.build(validation.normalizedRequest(), attractions);
    }

    @Action
    public VacationPlanModels.BudgetBreakdown calculateBudget(
            VacationPlanModels.TripRequestValidationResult validation,
            VacationPlanModels.FlightOptions flights,
            VacationPlanModels.HotelOptions hotels,
            VacationPlanModels.DailyItinerary itinerary
    ) {
        if (!validation.valid()) {
            return new VacationPlanModels.BudgetBreakdown(0, 0, 0, 0, 0, 0, 0, properties.getDefaultCurrency());
        }
        return budgetCalculator.calculate(validation.normalizedRequest(), flights, hotels, itinerary);
    }

    @AchievesGoal(description = "Produce a structured JSON vacation plan")
    @Action
    public VacationPlanModels.TripPlan composeTripPlan(
            UserInput userInput,
            VacationPlanModels.TripRequestValidationResult validation,
            VacationPlanModels.DestinationOptions destinations,
            VacationPlanModels.SelectedDestination selected,
            VacationPlanModels.FlightOptions flights,
            VacationPlanModels.HotelOptions hotels,
            VacationPlanModels.DailyItinerary itinerary,
            VacationPlanModels.BudgetBreakdown budget
    ) {
        var warnings = new ArrayList<>(validation.warnings());
        if (!validation.valid()) {
            warnings.add("Missing required fields: " + String.join(", ", validation.missingFields()));
        }

        var assumptions = new ArrayList<String>();
        if (isBlank(validation.normalizedRequest().destination())) {
            assumptions.add("Destination was selected from provider suggestions");
        }
        if (validation.normalizedRequest().budgetMax() <= 0) {
            assumptions.add("Budget defaults were used because no budget was provided");
        }

        return new VacationPlanModels.TripPlan(
                userInput.getContent(),
                destinations.items(),
                selected.destination(),
                flights.items(),
                hotels.items(),
                itinerary.days(),
                budget,
                assumptions,
                warnings,
                Instant.now()
        );
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static List<String> safeList(List<String> source) {
        return source == null ? List.of() : source;
    }
}

