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

import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import com.embabel.agent.domain.io.UserInput;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shauli.vacationplanner.model.VacationPlanModels;
import com.shauli.vacationplanner.provider.VacationProviders;
import com.shauli.vacationplanner.provider.search.SerpApiSearchClient;
import com.shauli.vacationplanner.provider.search.WebTravelResearch;
import com.shauli.vacationplanner.provider.stub.StubAttractionsProvider;
import com.shauli.vacationplanner.provider.stub.StubDestinationInsightProvider;
import com.shauli.vacationplanner.provider.stub.StubFlightsProvider;
import com.shauli.vacationplanner.provider.stub.StubHotelsProvider;
import com.shauli.vacationplanner.support.BudgetCalculator;
import com.shauli.vacationplanner.support.ItineraryBuilder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;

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

		agent = new VacationPlannerAgent(properties, new StubDestinationInsightProvider(), new StubFlightsProvider(),
				new StubHotelsProvider(), new StubAttractionsProvider(), new ItineraryBuilder(properties),
				new BudgetCalculator(properties), new WebTravelResearch(new SerpApiSearchClient("")));
	}

	@Test
	void buildDailyPlans_respectsMaxAttractionsPerDay() {
		var request = new VacationPlanModels.TripRequest("New York", "Lisbon", LocalDate.of(2026, 12, 10),
				LocalDate.of(2026, 12, 12), 2, "couple", 2000, 3000, "USD", List.of("food"), List.of());

		var validation = agent.validateTripRequest(request);
		var destinations = agent.resolveDestinationOptions(validation, null);
		var selected = agent.selectDestination(destinations);
		var attractions = agent.fetchAttractions(validation, selected, null);
		var itinerary = agent.buildDailyPlans(validation, attractions);

		assertThat(itinerary.days()).hasSize(3);
		assertThat(itinerary.days()).allSatisfy(day -> assertThat(day.activities()).hasSizeLessThanOrEqualTo(2));
	}

	@Test
	void composeTripPlan_returnsStructuredPlanForHappyPath() {
		var input = new UserInput(
				"Plan a trip from Boston to Prague from 2026-11-01 to 2026-11-04 for 2 travelers with $2400 budget");

		var request = bostonRequest();
		var validation = agent.validateTripRequest(request);
		var destinations = agent.resolveDestinationOptions(validation, null);
		var selected = agent.selectDestination(destinations);
		var flights = agent.fetchFlightOptions(validation, selected);
		var hotels = agent.fetchHotelOptions(validation, selected);
		var attractions = agent.fetchAttractions(validation, selected, null);
		var itinerary = agent.buildDailyPlans(validation, attractions);
		var budget = agent.calculateBudget(validation, flights, hotels, itinerary);
		var plan = agent.composeTripPlan(input, validation, destinations, selected, flights, hotels, itinerary, budget);

		assertThat(plan.selectedDestination()).isNotNull();
		assertThat(plan.flights()).isNotEmpty();
		assertThat(plan.hotels()).isNotEmpty();
		assertThat(plan.dailyPlans()).isNotEmpty();
		assertThat(plan.budget().total()).isGreaterThan(0);
		assertThat(plan.warnings()).anySatisfy(w -> assertThat(w).contains("Flights are SAMPLE DATA"));
		assertThat(plan.warnings()).anySatisfy(w -> assertThat(w).contains("Hotels are SAMPLE DATA"));
		assertThat(plan.warnings()).anySatisfy(
				w -> assertThat(w).contains("Attractions and their ratings and review counts are sample data"));
	}

	@Test
	void planTrip_returnsActionableErrorsWithoutRunningProviders() throws Exception {
		var input = new UserInput("Need a fun vacation with museums and food");
		var properties = new VacationPlannerProperties();
		var destinations = mock(VacationProviders.DestinationInsightProvider.class);
		var flights = mock(VacationProviders.FlightsProvider.class);
		var hotels = mock(VacationProviders.HotelsProvider.class);
		var attractions = mock(VacationProviders.AttractionsProvider.class);
		var research = mock(WebTravelResearch.class);
		var itinerary = mock(ItineraryBuilder.class);
		var budget = mock(BudgetCalculator.class);
		var validatingAgent = new VacationPlannerAgent(properties, destinations, flights, hotels, attractions,
				itinerary, budget, research);
		var request = new VacationPlanModels.TripRequest(null, null, null, null, 0, null, 0, 0, "USD",
				List.of("museum", "food"), List.of());
		var validation = validatingAgent.validateTripRequest(request);
		var plan = validatingAgent.planTrip(input, validation, null);

		assertThat(validation.valid()).isFalse();
		assertThat(plan.status()).isEqualTo("VALIDATION_FAILED");
		assertThat(plan.validationErrors()).extracting(VacationPlanModels.ValidationError::field)
				.containsExactly("origin", "startDate", "endDate");
		assertThat(plan.validationErrors().getFirst().message()).contains("departure city or airport");
		assertThat(plan.budget()).isNull();
		assertThat(plan.assumptions()).isEmpty();
		assertThat(plan.warnings()).isEmpty();
		var json = new ObjectMapper().findAndRegisterModules().writeValueAsString(plan);
		assertThat(json).contains("\"status\":\"VALIDATION_FAILED\"", "\"field\":\"origin\"", "\"budget\":null");
		verifyNoInteractions(destinations, flights, hotels, attractions, research, itinerary, budget);
	}

	@Test
	void planTrip_reportsMissingOriginAndInvalidDateRanges() {
		var input = new UserInput("Family trip to Barcelona");
		for (var end : List.of(LocalDate.of(2027, 2, 20), LocalDate.of(2027, 2, 19))) {
			var request = new VacationPlanModels.TripRequest(null, "Barcelona", LocalDate.of(2027, 2, 20), end, 2,
					"family", 0, 0, "USD", List.of(), List.of());
			var plan = agent.planTrip(input, agent.validateTripRequest(request), null);
			assertThat(plan.validationErrors()).extracting(VacationPlanModels.ValidationError::field)
					.containsExactly("origin", "dateRange");
			assertThat(plan.validationErrors().getLast().message()).contains("must be after");
		}
	}

	@Test
	void planKeepsAllAttractionsAndExcludesLegacyScheduleCosts() throws Exception {
		var properties = new VacationPlannerProperties();
		properties.setMaxAttractionsPerDay(2);
		var items = java.util.stream.IntStream.range(0, 9)
				.mapToObj(i -> new VacationPlanModels.AttractionOption("Attraction " + i, "Museum", 50, 1,
						"https://example.org/" + i, 4.5, 100, "Description", "https://images.example.org/a.jpg"))
				.toList();
		var provider = mock(VacationProviders.AttractionsProvider.class);
		when(provider.findAttractions(any(), any())).thenReturn(items);
		var planner = new VacationPlannerAgent(properties, new StubDestinationInsightProvider(),
				new StubFlightsProvider(), new StubHotelsProvider(), provider, new ItineraryBuilder(properties),
				new BudgetCalculator(properties), new WebTravelResearch(new SerpApiSearchClient("")));
		var request = new VacationPlanModels.TripRequest("Boston", "Prague", LocalDate.of(2027, 2, 20),
				LocalDate.of(2027, 2, 21), 2, "couple", 0, 0, "USD", List.of(), List.of());
		var context = mock(com.embabel.agent.api.common.OperationContext.class);
		var event = new java.util.concurrent.atomic.AtomicReference<VacationPlanModels.AttractionOptions>();
		TripProgress progress = (type, value) -> {
			if ("attractions".equals(type)) {
				event.set((VacationPlanModels.AttractionOptions) value);
			}
		};
		when(context.get("progress")).thenReturn(progress);
		var validation = planner.validateTripRequest(request);
		var plan = planner.planTrip(new UserInput("Prague"), validation, context);
		assertThat(plan.attractions()).containsExactlyElementsOf(items);
		assertThat(event.get().items()).isEqualTo(plan.attractions());
		assertThat(plan.dailyPlans().stream().mapToLong(day -> day.activities().size()).sum()).isEqualTo(4);
		assertThat(plan.budget().activities()).isZero();
		assertThat(plan.warnings()).anySatisfy(w -> assertThat(w).contains("Activity costs are excluded", "selected"));
		assertThat(plan.warnings()).anySatisfy(w -> assertThat(w).contains("illustrative", "availability"));
		var standalone = planner.calculateBudget(validation, new VacationPlanModels.FlightOptions(List.of()),
				new VacationPlanModels.HotelOptions(List.of()),
				planner.buildDailyPlans(validation, new VacationPlanModels.AttractionOptions(items)));
		assertThat(standalone.activities()).isEqualTo(200);
		var json = new ObjectMapper().findAndRegisterModules();
		assertThat(json.valueToTree(event.get()).path("items")).isEqualTo(json.valueToTree(plan).path("attractions"));
		assertThat(json.readValue(json.writeValueAsString(plan), VacationPlanModels.TripPlan.class).attractions())
				.isEqualTo(items);
		verify(provider).findAttractions(any(), any());
	}

	@Test
	void planDoesNotRepeatOrChargeForUnselectedAttractions() {
		var properties = new VacationPlannerProperties();
		properties.setMaxAttractionsPerDay(2);
		var attraction = new VacationPlanModels.AttractionOption("Museum", "Museum", 50, 1, "https://example.org", 4.5,
				100, null, null);
		var planner = new VacationPlannerAgent(properties, new StubDestinationInsightProvider(),
				new StubFlightsProvider(), new StubHotelsProvider(), (request, destination) -> List.of(attraction),
				new ItineraryBuilder(properties), new BudgetCalculator(properties),
				new WebTravelResearch(new SerpApiSearchClient("")));
		var validation = planner.validateTripRequest(bostonRequest());
		var plan = planner.planTrip(new UserInput("Prague"), validation, null);
		assertThat(plan.dailyPlans().stream().flatMap(day -> day.activities().stream()).toList())
				.containsExactly(attraction);
		assertThat(plan.attractions()).containsExactly(attraction);
		assertThat(plan.budget().activities()).isZero();
		assertThat(plan.warnings()).anySatisfy(w -> assertThat(w).contains("Activity costs are excluded", "selected"));
	}

	@Test
	void hybridAttractionsIncludeRestaurantSuggestionsInDailyPlan() {
		var properties = new VacationPlannerProperties();
		properties.getProviders().setMode("hybrid");
		var research = mock(WebTravelResearch.class);
		var attraction = new VacationPlanModels.AttractionOption("Museum", "Museum", 0, 0, "https://example.org", 4.5,
				100, null, null);
		var lunch = new VacationPlanModels.RestaurantOption("Lunch", "Restaurant", "Main Street",
				"https://example.org/lunch", 4.5, 100);
		var dinner = new VacationPlanModels.RestaurantOption("Dinner", "Restaurant", null, "https://example.org/dinner",
				4.2, 150);
		when(research.mapAttractions(any())).thenReturn(new VacationPlanModels.AttractionOptions(List.of(attraction)));
		when(research.restaurants(any()))
				.thenReturn(new VacationPlanModels.RestaurantOptions(List.of(lunch, dinner), List.of("Check hours")));
		var planner = new VacationPlannerAgent(properties, new StubDestinationInsightProvider(),
				new StubFlightsProvider(), new StubHotelsProvider(), new StubAttractionsProvider(),
				new ItineraryBuilder(properties), new BudgetCalculator(properties), research);
		var start = LocalDate.now().plusDays(10);
		var request = new VacationPlanModels.TripRequest(null, "Paris", start, start.plusDays(1), 1, "solo", 0, 0,
				"USD", List.of(), List.of(), 1, 0, List.of(), false, false, true);
		var plan = planner.planTrip(new UserInput("Paris"), planner.validateTripRequest(request), null);
		assertThat(plan.dailyPlans().getFirst().lunch()).isEqualTo(lunch);
		assertThat(plan.dailyPlans().getFirst().dinner()).isEqualTo(dinner);
		assertThat(plan.dailyPlans().get(1).lunch()).isNull();
		assertThat(plan.warnings()).contains("Check hours");
		verify(research).restaurants(any());
	}

	@Test
	void failedAttractionsAreReportedInStreamAndFinalPlan() {
		var properties = new VacationPlannerProperties();
		var planner = new VacationPlannerAgent(properties, new StubDestinationInsightProvider(),
				new StubFlightsProvider(), new StubHotelsProvider(), (request, destination) -> {
					throw new IllegalStateException("unavailable");
				}, new ItineraryBuilder(properties), new BudgetCalculator(properties),
				new WebTravelResearch(new SerpApiSearchClient("")));
		var context = mock(com.embabel.agent.api.common.OperationContext.class);
		var event = new java.util.concurrent.atomic.AtomicReference<VacationPlanModels.AttractionOptions>();
		TripProgress progress = (type, value) -> {
			if ("attractions".equals(type)) {
				event.set((VacationPlanModels.AttractionOptions) value);
			}
		};
		when(context.get("progress")).thenReturn(progress);
		var plan = planner.planTrip(new UserInput("Prague"), planner.validateTripRequest(bostonRequest()), context);
		assertThat(event.get().items()).isEmpty();
		assertThat(event.get().items()).isEqualTo(plan.attractions());
		assertThat(event.get().warnings()).anySatisfy(w -> assertThat(w).contains("provider unavailable"));
		assertThat(plan.warnings()).containsAll(event.get().warnings());
	}

	@Test
	void planTrip_completesWithValidRequest() {
		var plan = agent.planTrip(new UserInput("Boston to Prague"), agent.validateTripRequest(bostonRequest()), null);
		assertThat(plan.status()).isEqualTo("COMPLETED");
		assertThat(plan.validationErrors()).isEmpty();
		assertThat(plan.selectedDestination()).isNotNull();
		assertThat(plan.budget().total()).isGreaterThan(0);
	}

	@Test
	void resolveDestinationOptions_suggestsDestinationsWhenInputHasNoDestination() {
		var request = new VacationPlanModels.TripRequest("Toronto", null, LocalDate.of(2026, 10, 1),
				LocalDate.of(2026, 10, 4), 2, "couple", 1500, 2200, "USD", List.of("food"), List.of());

		var validation = agent.validateTripRequest(request);
		var destinations = agent.resolveDestinationOptions(validation, null);

		assertThat(destinations.items()).isNotEmpty();
		assertThat(destinations.items()).allSatisfy(option -> assertThat(option.name()).isNotBlank());
	}

	@Test
	void calculateBudget_appliesConfiguredBuffer() {
		var request = new VacationPlanModels.TripRequest("Boston", "Prague", LocalDate.of(2026, 11, 1),
				LocalDate.of(2026, 11, 3), 2, "couple", 1800, 2400, "USD", List.of(), List.of());

		var validation = agent.validateTripRequest(request);
		var destinations = agent.resolveDestinationOptions(validation, null);
		var selected = agent.selectDestination(destinations);
		var flights = agent.fetchFlightOptions(validation, selected);
		var hotels = agent.fetchHotelOptions(validation, selected);
		var attractions = agent.fetchAttractions(validation, selected, null);
		var itinerary = agent.buildDailyPlans(validation, attractions);

		var budget = agent.calculateBudget(validation, flights, hotels, itinerary);

		double subtotal = budget.flights() + budget.lodging() + budget.activities() + budget.food()
				+ budget.transport();
		assertThat(budget.buffer()).isEqualTo(Math.round(subtotal * 0.10 * 100.0) / 100.0);
		assertThat(budget.total()).isEqualTo(Math.round((subtotal + budget.buffer()) * 100.0) / 100.0);
	}

	@Test
	void tripPlan_serializesToExpectedJsonShape() throws Exception {
		var input = new UserInput(
				"Plan a trip from Boston to Prague from 2026-11-01 to 2026-11-04 for 2 travelers with $2400 budget");

		var request = bostonRequest();
		var validation = agent.validateTripRequest(request);
		var destinations = agent.resolveDestinationOptions(validation, null);
		var selected = agent.selectDestination(destinations);
		var flights = agent.fetchFlightOptions(validation, selected);
		var hotels = agent.fetchHotelOptions(validation, selected);
		var attractions = agent.fetchAttractions(validation, selected, null);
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

	@Test
	void composeTripPlan_handlesPartialProviderFailureWithWarnings() {
		var properties = new VacationPlannerProperties();
		properties.setDefaultCurrency("USD");
		properties.setMaxAttractionsPerDay(2);
		properties.setMaxFlightOptions(3);
		properties.setMaxHotelOptions(3);
		properties.setBudgetBufferPercent(10);

		var failingAgent = new VacationPlannerAgent(properties, new StubDestinationInsightProvider(),
				new StubFlightsProvider(), (request, destination, maxOptions) -> {
					throw new RuntimeException("provider down");
				}, new StubAttractionsProvider(), new ItineraryBuilder(properties), new BudgetCalculator(properties),
				new WebTravelResearch(new SerpApiSearchClient("")));

		var input = new UserInput(
				"Plan a trip from Boston to Prague from 2026-11-01 to 2026-11-04 for 2 travelers with $2400 budget");
		var request = bostonRequest();
		var validation = failingAgent.validateTripRequest(request);
		var destinations = failingAgent.resolveDestinationOptions(validation, null);
		var selected = failingAgent.selectDestination(destinations);
		var flights = failingAgent.fetchFlightOptions(validation, selected);
		var hotels = failingAgent.fetchHotelOptions(validation, selected);
		var attractions = failingAgent.fetchAttractions(validation, selected, null);
		var itinerary = failingAgent.buildDailyPlans(validation, attractions);
		var budget = failingAgent.calculateBudget(validation, flights, hotels, itinerary);
		var plan = failingAgent.composeTripPlan(input, validation, destinations, selected, flights, hotels, itinerary,
				budget);

		assertThat(hotels.items()).isEmpty();
		assertThat(plan.warnings()).anySatisfy(w -> assertThat(w).contains("Hotels provider unavailable"));
		assertThat(plan.flights()).isNotEmpty();
	}

	@Test
	void composeTripPlan_returnsNonEmptyPlanForFamilyRequest() {
		var input = new UserInput(
				"Plan a trip from Newark to Puerto Rico from 2026-12-22 to 2026-12-30 for 2 adults and 2 kids ages 12 and 14 with budget 10000 USD");

		var request = new VacationPlanModels.TripRequest("Newark", "Puerto Rico", LocalDate.of(2026, 12, 22),
				LocalDate.of(2026, 12, 30), 4, "family", 8000, 10000, "USD", List.of(), List.of());
		var validation = agent.validateTripRequest(request);
		var destinations = agent.resolveDestinationOptions(validation, null);
		var selected = agent.selectDestination(destinations);
		var flights = agent.fetchFlightOptions(validation, selected);
		var hotels = agent.fetchHotelOptions(validation, selected);
		var attractions = agent.fetchAttractions(validation, selected, null);
		var itinerary = agent.buildDailyPlans(validation, attractions);
		var budget = agent.calculateBudget(validation, flights, hotels, itinerary);
		var plan = agent.composeTripPlan(input, validation, destinations, selected, flights, hotels, itinerary, budget);

		assertThat(validation.valid()).isTrue();
		assertThat(request.travelers()).isEqualTo(4);
		assertThat(plan.selectedDestination()).isNotNull();
		assertThat(plan.flights()).isNotEmpty();
		assertThat(plan.hotels()).isNotEmpty();
		assertThat(plan.dailyPlans()).isNotEmpty();
		assertThat(plan.warnings()).anySatisfy(w -> assertThat(w).contains("SAMPLE DATA"));
	}

	@Test
	void stubProviders_returnMappedDtosWithExpectedFields() {
		var request = new VacationPlanModels.TripRequest("Boston", "Prague", LocalDate.of(2026, 11, 1),
				LocalDate.of(2026, 11, 4), 2, "couple", 1800, 2400, "USD", List.of("food"), List.of());

		var destination = new StubDestinationInsightProvider().suggestDestinations(request).getFirst();
		var flights = new StubFlightsProvider().findFlights(request, destination, 2);
		var hotels = new StubHotelsProvider().findHotels(request, destination, 2);
		var attractions = new StubAttractionsProvider().findAttractions(request, destination);

		assertThat(destination.name()).isNotBlank();
		assertThat(destination.country()).isNotBlank();

		assertThat(flights).hasSize(2);
		assertThat(flights).allSatisfy(flight -> {
			assertThat(flight.carrier()).isNotBlank();
			assertThat(flight.price()).isGreaterThan(0);
			assertThat(flight.currency()).isEqualTo("USD");
			assertThat(flight.carrier()).startsWith("SAMPLE ");
			assertThat(flight.bookingUrl()).isNull();
		});

		assertThat(hotels).hasSize(2);
		assertThat(hotels).allSatisfy(hotel -> {
			assertThat(hotel.name()).isNotBlank();
			assertThat(hotel.nightlyRate()).isGreaterThan(0);
			assertThat(hotel.name()).startsWith("SAMPLE ");
			assertThat(hotel.bookingUrl()).isNull();
		});

		assertThat(attractions).isNotEmpty();
		assertThat(attractions).allSatisfy(attraction -> {
			assertThat(attraction.name()).isNotBlank();
			assertThat(attraction.category()).isNotBlank();
			assertThat(attraction.name()).startsWith("SAMPLE ");
			assertThat(attraction.sourceUrl()).isNull();
			assertThat(attraction.rating()).isEqualTo(4.0);
			assertThat(attraction.reviews()).isEqualTo(100);
			assertThat(attraction.description()).isNull();
			assertThat(attraction.imageUrl()).isNull();
		});
	}

	@Test
	void hybridResearchFailureKeepsRequestedDestinationAndSearchesTravel() {
		var properties = new VacationPlannerProperties();
		properties.getProviders().setMode("hybrid");
		var hybridAgent = new VacationPlannerAgent(properties, new StubDestinationInsightProvider(),
				new StubFlightsProvider(), new StubHotelsProvider(), new StubAttractionsProvider(),
				new ItineraryBuilder(properties), new BudgetCalculator(properties),
				new WebTravelResearch(new SerpApiSearchClient("")));

		var validation = hybridAgent.validateTripRequest(bostonRequest());
		var destinations = hybridAgent.resolveDestinationOptions(validation, null);
		var selected = hybridAgent.selectDestination(destinations);
		assertThat(destinations.items()).extracting(VacationPlanModels.DestinationOption::name)
				.containsExactly("Prague");
		assertThat(destinations.warnings()).anySatisfy(w -> assertThat(w).contains("SERPAPI_API_KEY"));
		assertThat(selected.destination().name()).isEqualTo("Prague");
		assertThat(hybridAgent.fetchFlightOptions(validation, selected).items()).isNotEmpty();
		assertThat(hybridAgent.fetchHotelOptions(validation, selected).items()).isNotEmpty();
	}

	@Test
	void noDestinationAndFailedResearchDoesNotInventOne() {
		var properties = new VacationPlannerProperties();
		properties.getProviders().setMode("hybrid");
		var hybridAgent = new VacationPlannerAgent(properties, new StubDestinationInsightProvider(),
				new StubFlightsProvider(), new StubHotelsProvider(), new StubAttractionsProvider(),
				new ItineraryBuilder(properties), new BudgetCalculator(properties),
				new WebTravelResearch(new SerpApiSearchClient("")));
		var request = new VacationPlanModels.TripRequest("Newark", null, LocalDate.of(2027, 2, 20),
				LocalDate.of(2027, 2, 22), 2, "couple", 0, 0, "USD", List.of(), List.of());
		var destinations = hybridAgent.resolveDestinationOptions(hybridAgent.validateTripRequest(request), null);
		assertThat(destinations.items()).isEmpty();
		assertThat(destinations.warnings()).anySatisfy(w -> assertThat(w).contains("No destination could be selected"));
	}

	@Test
	void namedDestinationSkipsResearchAndProducesFlightsAndHotels() {
		var properties = new VacationPlannerProperties();
		properties.getProviders().setMode("hybrid");
		var research = mock(WebTravelResearch.class);
		var context = mock(com.embabel.agent.api.common.OperationContext.class);
		var hybridAgent = new VacationPlannerAgent(properties, new StubDestinationInsightProvider(),
				new StubFlightsProvider(), new StubHotelsProvider(), new StubAttractionsProvider(),
				new ItineraryBuilder(properties), new BudgetCalculator(properties), research);
		var validation = hybridAgent.validateTripRequest(bostonRequest());
		when(research.mapAttractions(new VacationPlanModels.DestinationOption("Prague", null,
				"Destination provided in your request; research details were not verified.", 0, List.of())))
				.thenReturn(new VacationPlanModels.AttractionOptions(List.of()));
		var plan = hybridAgent.planTrip(new UserInput("Boston to Prague"), validation, context);
		assertThat(plan.selectedDestination().name()).isEqualTo("Prague");
		assertThat(plan.selectedDestination().sourceUrls()).isEmpty();
		assertThat(plan.flights()).isNotEmpty();
		assertThat(plan.hotels()).isNotEmpty();
		verify(research, never()).destinations(validation.normalizedRequest(), context);
		verify(research, never()).attractions(any(), any(), any());
	}

	@Test
	void hybridAttractionsSelectMapsOnlyWhenPreferencesAreBlank() {
		var properties = new VacationPlannerProperties();
		properties.getProviders().setMode("hybrid");
		var research = mock(WebTravelResearch.class);
		var context = mock(com.embabel.agent.api.common.OperationContext.class);
		var hybridAgent = new VacationPlannerAgent(properties, new StubDestinationInsightProvider(),
				new StubFlightsProvider(), new StubHotelsProvider(), new StubAttractionsProvider(),
				new ItineraryBuilder(properties), new BudgetCalculator(properties), research);
		var destination = new VacationPlanModels.DestinationOption("Prague", null, "requested", 0);
		var selected = new VacationPlanModels.SelectedDestination(destination);
		var expected = new VacationPlanModels.AttractionOptions(List.of());
		when(research.mapAttractions(destination)).thenReturn(expected);
		when(research.attractions(any(), eq(destination), eq(context))).thenReturn(expected);
		for (var preferences : List.of(List.<String>of(), List.of("  "))) {
			var request = new VacationPlanModels.TripRequest("Boston", "Prague", LocalDate.of(2027, 2, 20),
					LocalDate.of(2027, 2, 22), 2, "couple", 0, 0, "USD", preferences, List.of());
			assertThat(hybridAgent.fetchAttractions(hybridAgent.validateTripRequest(request), selected, context))
					.isEqualTo(expected);
		}
		var request = new VacationPlanModels.TripRequest("Boston", "Prague", LocalDate.of(2027, 2, 20),
				LocalDate.of(2027, 2, 22), 2, "couple", 0, 0, "USD", List.of("museums"), List.of());
		var validation = hybridAgent.validateTripRequest(request);
		assertThat(hybridAgent.fetchAttractions(validation, selected, context)).isEqualTo(expected);
		verify(research, times(2)).mapAttractions(destination);
		verify(research).attractions(validation.normalizedRequest(), destination, context);
	}

	@Test
	void requestedDestinationTakesPriorityOverResearchAlternatives() {
		var properties = new VacationPlannerProperties();
		properties.getProviders().setMode("hybrid");
		var research = mock(WebTravelResearch.class);
		var context = mock(com.embabel.agent.api.common.OperationContext.class);
		var hybridAgent = new VacationPlannerAgent(properties, new StubDestinationInsightProvider(),
				new StubFlightsProvider(), new StubHotelsProvider(), new StubAttractionsProvider(),
				new ItineraryBuilder(properties), new BudgetCalculator(properties), research);
		var validation = hybridAgent.validateTripRequest(bostonRequest());
		var alternative = new VacationPlanModels.DestinationOption("Berlin", "Germany", "Alternative", 0);
		var requested = new VacationPlanModels.DestinationOption("Prague", "Czechia", "Research", 0,
				List.of("https://example.org"));
		when(research.destinations(validation.normalizedRequest(), context))
				.thenReturn(new VacationPlanModels.DestinationOptions(List.of(alternative, requested)));
		var options = hybridAgent.resolveDestinationOptions(validation, context);
		assertThat(options.items()).containsExactly(requested, alternative);
		assertThat(hybridAgent.selectDestination(options).destination()).isEqualTo(requested);
	}

	@ParameterizedTest
	@CsvSource({"true,false,false", "false,true,false", "false,false,true", "true,true,false", "true,false,true",
			"false,true,true", "true,true,true"})
	void planRunsOnlySelectedSearches(boolean flights, boolean stay, boolean attractions) {
		var properties = new VacationPlannerProperties();
		properties.setMaxFlightOptions(2);
		properties.setMaxHotelOptions(2);
		var flightProvider = spy(new StubFlightsProvider());
		var hotelProvider = spy(new StubHotelsProvider());
		var attractionProvider = spy(new StubAttractionsProvider());
		var destinationProvider = spy(new StubDestinationInsightProvider());
		var selectiveAgent = new VacationPlannerAgent(properties, destinationProvider, flightProvider, hotelProvider,
				attractionProvider, new ItineraryBuilder(properties), new BudgetCalculator(properties),
				new WebTravelResearch(new SerpApiSearchClient("")));
		var request = new VacationPlanModels.TripRequest(flights ? "Newark" : null, "Barcelona",
				LocalDate.of(2027, 2, 20), LocalDate.of(2027, 2, 22), 2, "family", 0, 0, "USD", List.of(), List.of(), 2,
				0, List.of(), flights, stay, attractions);
		var validation = selectiveAgent.validateTripRequest(request);
		assertThat(validation.valid()).isTrue();
		var plan = selectiveAgent.planTrip(new UserInput("Barcelona"), validation, null);
		assertThat(plan.selectedDestination().name()).isEqualTo("Barcelona");
		assertThat(plan.flights().isEmpty()).isEqualTo(!flights);
		assertThat(plan.hotels().isEmpty()).isEqualTo(!stay);
		assertThat(plan.dailyPlans().isEmpty()).isEqualTo(!attractions);
		assertThat(plan.budget() != null).isEqualTo(flights && stay && attractions);
		verify(flightProvider, times(flights ? 1 : 0)).searchFlights(any(), any(), anyInt());
		verify(hotelProvider, times(stay ? 1 : 0)).searchHotels(any(), any(), anyInt());
		verify(attractionProvider, times(attractions ? 1 : 0)).findAttractions(any(), any());
		verifyNoInteractions(destinationProvider);
	}

	@Test
	void flightAndStaySearchesRunConcurrently() {
		var properties = new VacationPlannerProperties();
		var bothStarted = new CountDownLatch(2);
		var overlapped = new AtomicBoolean(true);
		VacationProviders.FlightsProvider flights = (request, destination, max) -> {
			bothStarted.countDown();
			try {
				if (!bothStarted.await(5, TimeUnit.SECONDS)) {
					overlapped.set(false);
				}
			} catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException(ex);
			}
			return List.of();
		};
		VacationProviders.HotelsProvider stays = (request, destination, max) -> {
			bothStarted.countDown();
			try {
				if (!bothStarted.await(5, TimeUnit.SECONDS)) {
					overlapped.set(false);
				}
			} catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException(ex);
			}
			return List.of();
		};
		var planner = new VacationPlannerAgent(properties, new StubDestinationInsightProvider(), flights, stays,
				new StubAttractionsProvider(), new ItineraryBuilder(properties), new BudgetCalculator(properties),
				new WebTravelResearch(new SerpApiSearchClient("")));
		var request = new VacationPlanModels.TripRequest("Newark", "Barcelona", LocalDate.of(2027, 2, 20),
				LocalDate.of(2027, 2, 22), 2, "couple", 0, 0, "USD", List.of(), List.of(), 2, 0, List.of(), true, true,
				false);
		planner.planTrip(new UserInput("Barcelona"), planner.validateTripRequest(request), null);
		assertThat(bothStarted.getCount()).isZero();
		assertThat(overlapped).isTrue();
	}

	@Test
	void publishesCompletedCategoryBeforeSlowerSearchFinishes() throws Exception {
		var properties = new VacationPlannerProperties();
		var flightPublished = new CountDownLatch(1);
		var releaseStay = new CountDownLatch(1);
		VacationProviders.FlightsProvider flights = (request, destination, max) -> List.of();
		VacationProviders.HotelsProvider stays = (request, destination, max) -> {
			try {
				if (!releaseStay.await(5, TimeUnit.SECONDS)) {
					throw new IllegalStateException("stay timed out");
				}
			} catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException(ex);
			}
			return List.of();
		};
		var planner = new VacationPlannerAgent(properties, new StubDestinationInsightProvider(), flights, stays,
				new StubAttractionsProvider(), new ItineraryBuilder(properties), new BudgetCalculator(properties),
				new WebTravelResearch(new SerpApiSearchClient("")));
		var request = new VacationPlanModels.TripRequest("Newark", "Barcelona", LocalDate.of(2027, 2, 20),
				LocalDate.of(2027, 2, 22), 2, "couple", 0, 0, "USD", List.of(), List.of(), 2, 0, List.of(), true, true,
				false);
		var context = mock(com.embabel.agent.api.common.OperationContext.class);
		TripProgress progress = (type, value) -> {
			if ("flights".equals(type)) {
				flightPublished.countDown();
			}
		};
		when(context.get("progress")).thenReturn(progress);
		try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
			var result = executor.submit(
					() -> planner.planTrip(new UserInput("Barcelona"), planner.validateTripRequest(request), context));
			try {
				assertThat(flightPublished.await(3, TimeUnit.SECONDS)).isTrue();
				assertThat(result.isDone()).isFalse();
			} finally {
				releaseStay.countDown();
			}
			assertThat(result.get(5, TimeUnit.SECONDS).status()).isEqualTo("COMPLETED");
		}
	}

	private static VacationPlanModels.TripRequest bostonRequest() {
		return new VacationPlanModels.TripRequest("Boston", "Prague", LocalDate.of(2026, 11, 1),
				LocalDate.of(2026, 11, 4), 2, "couple", 1920, 2400, "USD", List.of(), List.of());
	}
}
