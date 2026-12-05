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
package com.shauli.vacationplanner.provider.search;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executors;

import com.fasterxml.jackson.databind.JsonNode;
import com.shauli.vacationplanner.model.VacationPlanModels;
import com.shauli.vacationplanner.provider.VacationProviders;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "embabel.vacation.providers.mode", havingValue = "hybrid")
public class SerpApiFlightsProvider implements VacationProviders.FlightsProvider {
	private final SerpApiSearchClient client;

	public SerpApiFlightsProvider(SerpApiSearchClient client) {
		this.client = client;
	}

	@Override
	public List<VacationPlanModels.FlightOption> findFlights(VacationPlanModels.TripRequest request,
			VacationPlanModels.DestinationOption destination, int maxOptions) {
		return searchFlights(request, destination, maxOptions).items();
	}

	@Override
	public VacationPlanModels.FlightOptions searchFlights(VacationPlanModels.TripRequest request,
			VacationPlanModels.DestinationOption destination, int maxOptions) {
		var guests = TravelGuests.from(request, true);
		if (guests.ages().stream().anyMatch(age -> age < 2)) {
			throw new TravelSearchException(
					"Flight searches for infants require an explicit seat or lap choice, which is not supported yet.");
		}
		if (request.startDate() == null || request.endDate() == null
				|| !request.endDate().isAfter(request.startDate())) {
			throw new TravelSearchException("Specify a return date after the outbound date.");
		}
		if (List.of(request.departureDaysBefore(), request.departureDaysAfter(), request.returnDaysBefore(),
				request.returnDaysAfter()).stream().anyMatch(days -> days < 0 || days > 2)) {
			throw new TravelSearchException("Flight flexibility must be between 0 and 2 days in each direction.");
		}
		Location origin;
		Location target;
		try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
			var originFuture = CompletableFuture.supplyAsync(() -> resolveLocation(request.origin()), executor);
			var targetFuture = CompletableFuture.supplyAsync(() -> resolveLocation(destination.name()), executor);
			try {
				origin = originFuture.join();
				target = targetFuture.join();
			} catch (CompletionException ex) {
				if (ex.getCause() instanceof TravelSearchException failure) {
					throw failure;
				}
				throw ex;
			}
		}
		var params = new LinkedHashMap<String, String>();
		params.put("engine", "google_flights");
		params.put("departure_id", origin.id());
		params.put("arrival_id", target.id());
		params.put("adults", Integer.toString(guests.adults()));
		params.put("children", Integer.toString(guests.children()));
		params.put("currency", request.currency());
		params.put("type", "1");
		if (request.constraints() != null
				&& request.constraints().stream().anyMatch("direct flights only"::equalsIgnoreCase)) {
			params.put("stops", "1");
		}
		var dates = new ArrayList<DatePair>();
		LocalDate today = LocalDate.now();
		for (int outbound = -request.departureDaysBefore(); outbound <= request.departureDaysAfter(); outbound++) {
			LocalDate departureDate = request.startDate().plusDays(outbound);
			for (int inbound = -request.returnDaysBefore(); inbound <= request.returnDaysAfter(); inbound++) {
				LocalDate returnDate = request.endDate().plusDays(inbound);
				if (!departureDate.isBefore(today) && returnDate.isAfter(departureDate)) {
					dates.add(new DatePair(departureDate, returnDate));
				}
			}
		}
		if (dates.isEmpty()) {
			throw new TravelSearchException("No valid future flight date combinations were found.");
		}
		var results = new ArrayList<DateResult>();
		try (var executor = Executors.newFixedThreadPool(Math.min(4, dates.size()))) {
			var futures = dates.stream()
					.map(pair -> CompletableFuture.supplyAsync(() -> searchDates(params, pair), executor)).toList();
			futures.forEach(future -> results.add(future.join()));
		}
		var flights = new ArrayList<VacationPlanModels.FlightOption>();
		int failed = 0;
		for (DateResult result : results) {
			if (result.error() != null) {
				failed++;
				continue;
			}
			for (String group : List.of("best_flights", "other_flights")) {
				for (JsonNode option : result.response().path(group)) {
					var segments = option.path("flights");
					if (!segments.isArray() || segments.isEmpty() || !option.path("price").isNumber()) {
						continue;
					}
					JsonNode first = segments.get(0);
					JsonNode last = segments.get(segments.size() - 1);
					flights.add(new VacationPlanModels.FlightOption(first.path("airline").asText("Unknown"),
							option.path("price").asDouble(), request.currency(),
							airport(first.path("departure_airport")), airport(last.path("arrival_airport")),
							segments.size() - 1, null,
							"Google Flights displayed round-trip price; passenger and return-leg details must be verified",
							result.observed(), result.dates().departure(), result.dates().returnDate()));
				}
			}
		}
		var warnings = new ArrayList<String>();
		if (failed == results.size()) {
			throw new TravelSearchException(
					"All " + failed + " flight date searches failed: " + results.getFirst().error());
		}
		if (failed > 0) {
			warnings.add(failed + " of " + results.size() + " flight date searches failed; results are incomplete: "
					+ results.stream().filter(result -> result.error() != null)
							.map(result -> result.dates().departure() + " to " + result.dates().returnDate()).toList()
					+ ".");
		}
		boolean flexible = request.departureDaysBefore() + request.departureDaysAfter() + request.returnDaysBefore()
				+ request.returnDaysAfter() > 0;
		if (flexible) {
			flights.sort(Comparator.comparingDouble(VacationPlanModels.FlightOption::price));
			warnings.add("Searched " + dates.size() + " valid flight date combinations; each may use a SerpApi search. "
					+ "Past dates and return dates not after departure were skipped. Stays and activities use the original dates.");
		}
		if (flights.size() > Math.max(1, maxOptions)) {
			flights = new ArrayList<>(flights.subList(0, Math.max(1, maxOptions)));
		}
		warnings.add("Flight search used Google Flights matches: " + origin.name() + " (" + origin.id() + ") to "
				+ target.name() + " (" + target.id() + "); confirm locations before booking.");
		warnings.add(
				"Google Flights prices and availability may change; SerpApi may return results cached up to one hour. Results show outbound segments; select a return flight and verify the total and passenger price basis on Google Flights. No booking link was provided.");
		if (flights.isEmpty()) {
			warnings.add("Google Flights returned no priced flight options.");
		}
		return new VacationPlanModels.FlightOptions(flights, warnings);
	}

	private Location resolveLocation(String input) {
		if (input == null || input.isBlank()) {
			throw new TravelSearchException("A named origin and destination are required for airport lookup.");
		}
		String query = input.trim().replaceAll("\\s+", " ");
		String cityName = query.split(",", 2)[0].trim();
		var queries = new LinkedHashSet<String>();
		queries.add("New York City".equalsIgnoreCase(cityName) ? "New York" : cityName);
		queries.add(cityName);
		queries.add(query);
		JsonNode suggestions = null;
		for (String candidate : queries) {
			suggestions = client.flightAutocomplete(candidate).path("suggestions");
			if (suggestions.isArray() && !suggestions.isEmpty()) {
				break;
			}
		}
		if (suggestions == null || !suggestions.isArray() || suggestions.isEmpty()) {
			throw new TravelSearchException("No airport or city matched: " + input);
		}
		JsonNode first = suggestions.get(0);
		JsonNode selected = first;
		String code = query.toUpperCase(Locale.ROOT);
		int cityScore = -1;
		String qualifier = query.contains(",") ? query.substring(query.indexOf(',') + 1).split(",", 2)[0].trim() : "";
		for (JsonNode suggestion : suggestions) {
			if (code.matches("[A-Z]{3}") && code.equals(suggestion.path("id").asText())
					&& "airport".equalsIgnoreCase(suggestion.path("type").asText())) {
				selected = suggestion;
				break;
			}
			if ("city".equalsIgnoreCase(suggestion.path("type").asText())
					&& (cityName.equalsIgnoreCase(suggestion.path("name").asText())
							|| (("New York City".equalsIgnoreCase(cityName) || "NYC".equalsIgnoreCase(cityName))
									&& "New York".equalsIgnoreCase(suggestion.path("name").asText())))) {
				String description = suggestion.path("description").asText("").toLowerCase(Locale.ROOT);
				int score = !qualifier.isBlank() && description.contains(qualifier.toLowerCase(Locale.ROOT)) ? 1 : 0;
				if (score > cityScore) {
					selected = suggestion;
					cityScore = score;
				}
			}
		}
		String id = selected.path("id").asText("");
		if (!id.matches("[A-Z]{3}|/[mg]/[A-Za-z0-9_]+")) {
			throw new TravelSearchException("Airport lookup returned no usable identifier for: " + input);
		}
		String name = selected.path("name").asText(id);
		String description = selected.path("description").asText("");
		if (!description.isBlank()) {
			name += ", " + description;
		}
		if ("city".equalsIgnoreCase(selected.path("type").asText())) {
			var airports = new LinkedHashSet<String>();
			boolean invalid = false;
			for (JsonNode airport : selected.path("airports")) {
				String airportId = airport.path("id").asText("");
				if (airportId.matches("[A-Z]{3}")) {
					airports.add(airportId);
				} else {
					invalid = true;
				}
			}
			boolean newYork = "New York".equalsIgnoreCase(selected.path("name").asText())
					&& query.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").matches(
							"nyc|new york(?: city)?(?:, (?:ny|new york|united states|ny, united states|new york, united states))?");
			if (!airports.isEmpty() && !invalid) {
				if (newYork) {
					airports.addAll(List.of("JFK", "LGA", "EWR"));
				}
				return new Location(String.join(",", airports),
						name + (newYork
								? " (Google Flights city airports plus JFK, LGA, EWR)"
								: " (Google Flights city airports)"));
			}
			if (newYork) {
				return new Location(id + ",JFK,LGA,EWR",
						name + " (Google Flights city; complete airport list unavailable, plus JFK, LGA, EWR)");
			}
			name += " (Google Flights city; complete airport list unavailable)";
		}
		return new Location(id, name);
	}

	private static String airport(JsonNode airport) {
		return airport.path("id").asText("") + " " + airport.path("time").asText("");
	}

	private record Location(String id, String name) {
	}

	private DateResult searchDates(Map<String, String> base, DatePair dates) {
		var params = new LinkedHashMap<>(base);
		params.put("outbound_date", dates.departure().toString());
		params.put("return_date", dates.returnDate().toString());
		try {
			return new DateResult(dates, client.request(params), Instant.now(), null);
		} catch (TravelSearchException ex) {
			return new DateResult(dates, null, null, ex.getMessage());
		}
	}

	private record DatePair(LocalDate departure, LocalDate returnDate) {
	}

	private record DateResult(DatePair dates, JsonNode response, Instant observed, String error) {
	}
}
