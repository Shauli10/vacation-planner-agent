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

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

import com.embabel.agent.api.annotation.AchievesGoal;
import com.embabel.agent.api.annotation.Action;
import com.embabel.agent.api.annotation.Agent;
import com.embabel.agent.api.common.OperationContext;
import com.embabel.agent.domain.io.UserInput;
import com.shauli.vacationplanner.model.VacationPlanModels;
import com.shauli.vacationplanner.provider.VacationProviders;
import com.shauli.vacationplanner.provider.search.TravelSearchException;
import com.shauli.vacationplanner.provider.search.WebTravelResearch;
import com.shauli.vacationplanner.support.BudgetCalculator;
import com.shauli.vacationplanner.support.ItineraryBuilder;
import com.shauli.vacationplanner.support.LoyaltyAdvisor;
import com.shauli.vacationplanner.support.ReviewQuality;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Agent(description = "Create a structured JSON vacation plan using web destination research and typed travel providers")
public class VacationPlannerAgent {
	private static final Logger log = LoggerFactory.getLogger(VacationPlannerAgent.class);

	private final VacationPlannerProperties properties;
	private final VacationProviders.DestinationInsightProvider destinationProvider;
	private final VacationProviders.FlightsProvider flightsProvider;
	private final VacationProviders.HotelsProvider hotelsProvider;
	private final VacationProviders.AttractionsProvider attractionsProvider;
	private final ItineraryBuilder itineraryBuilder;
	private final BudgetCalculator budgetCalculator;
	private final WebTravelResearch webResearch;

	public VacationPlannerAgent(VacationPlannerProperties properties,
			VacationProviders.DestinationInsightProvider destinationProvider,
			VacationProviders.FlightsProvider flightsProvider, VacationProviders.HotelsProvider hotelsProvider,
			VacationProviders.AttractionsProvider attractionsProvider, ItineraryBuilder itineraryBuilder,
			BudgetCalculator budgetCalculator, WebTravelResearch webResearch) {
		this.properties = properties;
		this.destinationProvider = destinationProvider;
		this.flightsProvider = flightsProvider;
		this.hotelsProvider = hotelsProvider;
		this.attractionsProvider = attractionsProvider;
		this.itineraryBuilder = itineraryBuilder;
		this.budgetCalculator = budgetCalculator;
		this.webResearch = webResearch;
	}

	@Action
	public VacationPlanModels.TripRequestValidationResult validateTripRequest(VacationPlanModels.TripRequest request) {
		var missing = new ArrayList<String>();
		var warnings = new ArrayList<String>();

		if (request.searchFlights() && isBlank(request.origin())) {
			missing.add("origin");
		}
		if (!request.searchFlights() && !request.searchStay() && !request.searchAttractions()) {
			missing.add("searchTypes");
		}
		if (request.startDate() == null) {
			missing.add("startDate");
		}
		if (request.endDate() == null) {
			missing.add("endDate");
		}
		if (request.startDate() != null && request.endDate() != null
				&& !request.endDate().isAfter(request.startDate())) {
			missing.add("dateRange");
		}
		if (request.departureDaysBefore() < 0 || request.departureDaysBefore() > 2 || request.departureDaysAfter() < 0
				|| request.departureDaysAfter() > 2 || request.returnDaysBefore() < 0 || request.returnDaysBefore() > 2
				|| request.returnDaysAfter() < 0 || request.returnDaysAfter() > 2) {
			missing.add("flightDateFlexibility");
		}

		int normalizedTravelers = request.travelers() <= 0 ? 1 : request.travelers();
		if (request.travelers() <= 0) {
			warnings.add("travelers was missing/invalid; defaulted to 1");
		}

		String currency = isBlank(request.currency()) ? properties.getDefaultCurrency() : request.currency();
		if (request.budgetMax() <= 0 && request.searchFlights() && request.searchStay()
				&& request.searchAttractions()) {
			warnings.add("budget was not provided; estimates use default assumptions");
		}

		var normalized = new VacationPlanModels.TripRequest(request.origin(), request.destination(),
				request.startDate(), request.endDate(), normalizedTravelers,
				isBlank(request.travelerProfile()) ? "solo" : request.travelerProfile(),
				Math.max(0, request.budgetMin()), Math.max(0, request.budgetMax()), currency,
				safeList(request.preferences()), safeList(request.constraints()), request.adults(), request.children(),
				request.childrenAges() == null ? List.of() : request.childrenAges(), request.searchFlights(),
				request.searchStay(), request.searchAttractions(), request.departureDaysBefore(),
				request.departureDaysAfter(), request.returnDaysBefore(), request.returnDaysAfter());

		return new VacationPlanModels.TripRequestValidationResult(missing.isEmpty(), normalized, missing, warnings);
	}

	public VacationPlanModels.DestinationOptions resolveDestinationOptions(
			VacationPlanModels.TripRequestValidationResult validation, OperationContext context) {
		if (!validation.valid()) {
			return new VacationPlanModels.DestinationOptions(List.of());
		}
		String requestedDestination = validation.normalizedRequest().destination();
		try {
			VacationPlanModels.DestinationOptions researched;
			if (isHybrid()) {
				researched = webResearch.destinations(validation.normalizedRequest(), context);
			} else {
				researched = new VacationPlanModels.DestinationOptions(
						destinationProvider.suggestDestinations(validation.normalizedRequest()),
						destinationProvider.isSampleData()
								? List.of("Destination suggestions are sample data, not live research.")
								: List.of());
			}
			if (isBlank(requestedDestination)) {
				return researched;
			}
			var options = new ArrayList<VacationPlanModels.DestinationOption>();
			var matched = researched.items().stream()
					.filter(option -> requestedDestination.trim().equalsIgnoreCase(option.name().trim())).findFirst();
			options.add(matched.orElseGet(() -> requestedDestination(requestedDestination)));
			researched.items().stream()
					.filter(option -> !requestedDestination.trim().equalsIgnoreCase(option.name().trim()))
					.forEach(options::add);
			return new VacationPlanModels.DestinationOptions(options, researched.warnings());
		} catch (RuntimeException ex) {
			String reason = ex instanceof TravelSearchException ? " " + ex.getMessage() : "";
			String continuation = isBlank(requestedDestination)
					? " No destination could be selected."
					: " Using the requested destination for travel searches.";
			return new VacationPlanModels.DestinationOptions(
					isBlank(requestedDestination) ? List.of() : List.of(requestedDestination(requestedDestination)),
					List.of((isHybrid() ? "Web destination research failed." : "Destination provider unavailable.")
							+ reason + continuation));
		}
	}

	private static VacationPlanModels.DestinationOption requestedDestination(String name) {
		return new VacationPlanModels.DestinationOption(name.trim(), null,
				"Destination provided in your request; research details were not verified.", 0, List.of());
	}

	public VacationPlanModels.SelectedDestination selectDestination(VacationPlanModels.DestinationOptions options) {
		if (options.items().isEmpty()) {
			return new VacationPlanModels.SelectedDestination(null);
		}
		return new VacationPlanModels.SelectedDestination(options.items().getFirst());
	}

	public VacationPlanModels.FlightOptions fetchFlightOptions(
			VacationPlanModels.TripRequestValidationResult validation,
			VacationPlanModels.SelectedDestination selected) {
		if (!validation.valid() || selected.destination() == null) {
			return new VacationPlanModels.FlightOptions(List.of());
		}
		try {
			var result = flightsProvider.searchFlights(validation.normalizedRequest(), selected.destination(),
					properties.getMaxFlightOptions());
			var warnings = new ArrayList<>(result.warnings());
			if (flightsProvider.isSampleData()) {
				warnings.add(
						"Flights are SAMPLE DATA, not real offers. Prices, schedules and availability are fabricated; booking links are unavailable.");
			}
			return new VacationPlanModels.FlightOptions(result.items(), warnings);
		} catch (RuntimeException ex) {
			return new VacationPlanModels.FlightOptions(List.of(),
					List.of("Flights provider unavailable; flight options omitted" + safeSearchError(ex)));
		}
	}

	public VacationPlanModels.HotelOptions fetchHotelOptions(VacationPlanModels.TripRequestValidationResult validation,
			VacationPlanModels.SelectedDestination selected) {
		if (!validation.valid() || selected.destination() == null) {
			return new VacationPlanModels.HotelOptions(List.of());
		}
		try {
			var result = hotelsProvider.searchHotels(validation.normalizedRequest(), selected.destination(),
					properties.getMaxHotelOptions());
			var warnings = new ArrayList<>(result.warnings());
			if (hotelsProvider.isSampleData()) {
				warnings.add(
						"Hotels are SAMPLE DATA, not real offers. Prices, ratings, review counts and availability are fabricated; booking links are unavailable.");
			}
			var items = result.items().stream()
					.filter(item -> ReviewQuality.meetsThreshold(item.rating(), item.reviews())).toList();
			if (items.size() < result.items().size()) {
				warnings.add(ReviewQuality.exclusionWarning("stay", result.items().size() - items.size()));
			}
			return new VacationPlanModels.HotelOptions(items, warnings);
		} catch (RuntimeException ex) {
			return new VacationPlanModels.HotelOptions(List.of(),
					List.of("Hotels provider unavailable; hotel options omitted" + safeSearchError(ex)));
		}
	}

	public VacationPlanModels.AttractionOptions fetchAttractions(
			VacationPlanModels.TripRequestValidationResult validation, VacationPlanModels.SelectedDestination selected,
			OperationContext context) {
		if (!validation.valid() || selected.destination() == null) {
			return new VacationPlanModels.AttractionOptions(List.of());
		}
		try {
			VacationPlanModels.AttractionOptions result;
			if (isHybrid()) {
				var request = validation.normalizedRequest();
				if (request.preferences().stream().allMatch(VacationPlannerAgent::isBlank)) {
					result = webResearch.mapAttractions(selected.destination());
				} else {
					result = webResearch.attractions(request, selected.destination(), context);
				}
			} else {
				result = new VacationPlanModels.AttractionOptions(
						attractionsProvider.findAttractions(validation.normalizedRequest(), selected.destination()),
						attractionsProvider.isSampleData()
								? List.of(
										"Attractions and their ratings and review counts are sample data; verify names, prices and opening hours before travel.",
										"Attraction opening and availability during your travel dates are unverified.")
								: List.of(
										"Attraction opening and availability during your travel dates are unverified."));
			}
			var items = result.items().stream()
					.filter(item -> ReviewQuality.meetsThreshold(item.rating(), item.reviews())).toList();
			var warnings = new ArrayList<>(result.warnings());
			if (items.size() < result.items().size()) {
				warnings.add(ReviewQuality.exclusionWarning("attraction", result.items().size() - items.size()));
			}
			return new VacationPlanModels.AttractionOptions(items, warnings);
		} catch (RuntimeException ex) {
			return new VacationPlanModels.AttractionOptions(List.of(),
					List.of("Attractions provider unavailable; activity options omitted"));
		}
	}

	public VacationPlanModels.DailyItinerary buildDailyPlans(VacationPlanModels.TripRequestValidationResult validation,
			VacationPlanModels.AttractionOptions attractions) {
		if (!validation.valid()) {
			return new VacationPlanModels.DailyItinerary(List.of());
		}
		return itineraryBuilder.build(validation.normalizedRequest(), attractions);
	}

	public VacationPlanModels.BudgetBreakdown calculateBudget(VacationPlanModels.TripRequestValidationResult validation,
			VacationPlanModels.FlightOptions flights, VacationPlanModels.HotelOptions hotels,
			VacationPlanModels.DailyItinerary itinerary) {
		if (!validation.valid()) {
			return new VacationPlanModels.BudgetBreakdown(0, 0, 0, 0, 0, 0, 0, properties.getDefaultCurrency());
		}
		return budgetCalculator.calculate(validation.normalizedRequest(), flights, hotels, itinerary);
	}

	@AchievesGoal(description = "Produce a structured JSON vacation plan")
	@Action
	public VacationPlanModels.TripPlan planTrip(UserInput userInput,
			VacationPlanModels.TripRequestValidationResult validation, OperationContext context) {
		if (!validation.valid()) {
			var errors = validation.missingFields().stream().map(VacationPlannerAgent::validationError).toList();
			return new VacationPlanModels.TripPlan(userInput.getContent(), List.of(), null, List.of(), List.of(),
					List.of(), null, List.of(), List.of(), Instant.now(), "VALIDATION_FAILED", errors);
		}

		var request = validation.normalizedRequest();
		Object progressValue = context == null ? null : context.get("progress");
		TripProgress progress = progressValue instanceof TripProgress observer ? observer : (type, value) -> {
		};
		Object loyaltyValue = context == null ? null : context.get("loyalty");
		var loyalty = loyaltyValue instanceof VacationPlanModels.LoyaltyPreferences value ? value : null;
		var destinations = isBlank(request.destination())
				? timed("destination research", () -> resolveDestinationOptions(validation, context))
				: new VacationPlanModels.DestinationOptions(List.of(requestedDestination(request.destination())));
		var selected = selectDestination(destinations);
		progress.publish("destination", destinations);
		try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
			var flightsFuture = CompletableFuture.supplyAsync(() -> {
				var result = request.searchFlights()
						? timed("flights", () -> fetchFlightOptions(validation, selected))
						: new VacationPlanModels.FlightOptions(List.of());
				if (request.searchFlights()) {
					progress.publish("flights", result);
				}
				return result;
			}, executor);
			var hotelsFuture = CompletableFuture.supplyAsync(() -> {
				var result = request.searchStay()
						? LoyaltyAdvisor.annotate(timed("stays", () -> fetchHotelOptions(validation, selected)),
								loyalty)
						: new VacationPlanModels.HotelOptions(List.of());
				if (request.searchStay()) {
					progress.publish("stays", result);
				}
				return result;
			}, executor);
			var restaurantsFuture = CompletableFuture.supplyAsync(() -> {
				if (!request.searchAttractions()) {
					return new VacationPlanModels.RestaurantOptions(List.of(), List.of());
				}
				if (!isHybrid()) {
					return new VacationPlanModels.RestaurantOptions(List.of(),
							List.of("Restaurant search is unavailable in sample mode."));
				}
				if (selected.destination() == null) {
					return new VacationPlanModels.RestaurantOptions(List.of(),
							List.of("Restaurant search skipped because no destination was resolved."));
				}
				try {
					var result = java.util.Objects.requireNonNull(
							timed("restaurants", () -> webResearch.restaurants(selected.destination())),
							"Restaurant search returned no result");
					var items = result.items().stream()
							.filter(item -> ReviewQuality.meetsThreshold(item.rating(), item.reviews())).toList();
					var warnings = new ArrayList<>(result.warnings());
					if (items.size() < result.items().size()) {
						warnings.add(
								ReviewQuality.exclusionWarning("restaurant", result.items().size() - items.size()));
					}
					return new VacationPlanModels.RestaurantOptions(items, warnings);
				} catch (RuntimeException ex) {
					log.warn("Restaurant search failed", ex);
					return new VacationPlanModels.RestaurantOptions(List.of(), List
							.of("Restaurant search failed; meal suggestions are unavailable" + safeSearchError(ex)));
				}
			}, executor);
			var attractions = request.searchAttractions()
					? timed("attractions", () -> fetchAttractions(validation, selected, context))
					: new VacationPlanModels.AttractionOptions(List.of());
			if (request.searchAttractions()) {
				progress.publish("attractions", attractions);
			}
			var itinerary = request.searchAttractions()
					? itineraryBuilder.build(request, attractions, restaurantsFuture.join())
					: new VacationPlanModels.DailyItinerary(List.of());
			var flights = flightsFuture.join();
			var hotels = hotelsFuture.join();
			var budget = request.searchFlights() && request.searchStay() && request.searchAttractions()
					? calculateBudget(validation, flights, hotels, new VacationPlanModels.DailyItinerary(List.of()))
					: null;
			return composeTripPlan(userInput, validation, destinations, selected, flights, hotels, itinerary, budget,
					attractions.items(), true);
		}
	}

	private static <T> T timed(String stage, Supplier<T> action) {
		long start = System.nanoTime();
		try {
			return action.get();
		} finally {
			log.info("Trip stage {} took {} ms", stage, (System.nanoTime() - start) / 1_000_000);
		}
	}

	public VacationPlanModels.TripPlan composeTripPlan(UserInput userInput,
			VacationPlanModels.TripRequestValidationResult validation,
			VacationPlanModels.DestinationOptions destinations, VacationPlanModels.SelectedDestination selected,
			VacationPlanModels.FlightOptions flights, VacationPlanModels.HotelOptions hotels,
			VacationPlanModels.DailyItinerary itinerary, VacationPlanModels.BudgetBreakdown budget) {
		return composeTripPlan(userInput, validation, destinations, selected, flights, hotels, itinerary, budget,
				itinerary.days().stream().flatMap(day -> day.activities().stream()).distinct().toList(), false);
	}

	private VacationPlanModels.TripPlan composeTripPlan(UserInput userInput,
			VacationPlanModels.TripRequestValidationResult validation,
			VacationPlanModels.DestinationOptions destinations, VacationPlanModels.SelectedDestination selected,
			VacationPlanModels.FlightOptions flights, VacationPlanModels.HotelOptions hotels,
			VacationPlanModels.DailyItinerary itinerary, VacationPlanModels.BudgetBreakdown budget,
			List<VacationPlanModels.AttractionOption> attractions, boolean activityCostsExcluded) {
		var warnings = new ArrayList<>(validation.warnings());
		warnings.addAll(destinations.warnings());
		warnings.addAll(flights.warnings());
		warnings.addAll(hotels.warnings());
		warnings.addAll(itinerary.warnings());
		if (!itinerary.days().isEmpty()) {
			warnings.add(
					"Daily plans are illustrative suggestions, not a confirmed schedule; route, timing and availability are unverified.");
		}
		if (budget != null && activityCostsExcluded) {
			warnings.add("Activity costs are excluded from the trip budget until attractions are selected.");
		}

		var assumptions = new ArrayList<String>();
		if (budget != null && (flightsProvider.isSampleData() || hotelsProvider.isSampleData())) {
			assumptions.add("Budget is an illustrative estimate using sample travel prices, not a quote.");
		}
		if (isHybrid() && budget != null) {
			assumptions.add(
					"Attractions use Google Maps, with LLM preference matching when preferences are provided; destination suggestions use snippets when no destination is specified. Unknown activity costs and flight prices with unverified passenger basis are excluded from the total.");
			warnings.add(
					"Budget excludes flight prices until the passenger price basis is verified; zero does not mean free.");
			if (flights.items().isEmpty() || hotels.items().isEmpty()) {
				warnings.add("Budget is incomplete: flight or lodging options are unavailable.");
			}
		}
		if (selected.destination() != null && isBlank(validation.normalizedRequest().destination())) {
			assumptions.add("Destination was selected from provider suggestions");
		}
		if (budget != null && validation.normalizedRequest().budgetMax() <= 0) {
			assumptions.add("Budget defaults were used because no budget was provided");
		}

		return new VacationPlanModels.TripPlan(userInput.getContent(), destinations.items(), selected.destination(),
				flights.items(), hotels.items(), itinerary.days(), budget, assumptions, warnings, Instant.now(),
				"COMPLETED", List.of(), attractions);
	}

	private static VacationPlanModels.ValidationError validationError(String field) {
		String message = switch (field) {
			case "origin" -> "Provide your departure city or airport.";
			case "startDate" -> "Provide the trip start or departure date.";
			case "endDate" -> "Provide the trip end or return date.";
			case "dateRange" -> "The end or return date must be after the start or departure date.";
			case "searchTypes" -> "Select flights, stays, attractions, or a combination.";
			default -> throw new IllegalStateException("Unrecognized validation field: " + field);
		};
		return new VacationPlanModels.ValidationError(field, message);
	}

	private boolean isHybrid() {
		return "hybrid".equals(properties.getProviders().getMode());
	}

	private static String safeSearchError(RuntimeException ex) {
		return ex instanceof TravelSearchException ? ": " + ex.getMessage() : "";
	}

	private static boolean isBlank(String value) {
		return value == null || value.isBlank();
	}

	private static List<String> safeList(List<String> source) {
		return source == null ? List.of() : source;
	}
}
