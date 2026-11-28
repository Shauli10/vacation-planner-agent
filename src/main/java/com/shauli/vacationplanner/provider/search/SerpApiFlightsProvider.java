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

import com.fasterxml.jackson.databind.JsonNode;
import com.shauli.vacationplanner.model.VacationPlanModels;
import com.shauli.vacationplanner.provider.VacationProviders;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executors;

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
		params.put("outbound_date", request.startDate().toString());
		params.put("return_date", request.endDate().toString());
		params.put("adults", Integer.toString(guests.adults()));
		params.put("children", Integer.toString(guests.children()));
		params.put("currency", request.currency());
		params.put("type", "1");
		if (request.constraints() != null
				&& request.constraints().stream().anyMatch("direct flights only"::equalsIgnoreCase)) {
			params.put("stops", "1");
		}
		JsonNode response = client.request(params);
		Instant observed = Instant.now();
		var flights = new ArrayList<VacationPlanModels.FlightOption>();
		for (String group : List.of("best_flights", "other_flights")) {
			for (JsonNode option : response.path(group)) {
				var segments = option.path("flights");
				if (!segments.isArray() || segments.isEmpty() || !option.path("price").isNumber()) {
					continue;
				}
				JsonNode first = segments.get(0);
				JsonNode last = segments.get(segments.size() - 1);
				flights.add(new VacationPlanModels.FlightOption(first.path("airline").asText("Unknown"),
						option.path("price").asDouble(), request.currency(), airport(first.path("departure_airport")),
						airport(last.path("arrival_airport")), segments.size() - 1, null,
						"Google Flights displayed round-trip price; passenger and return-leg details must be verified",
						observed));
				if (flights.size() >= Math.max(1, maxOptions)) {
					break;
				}
			}
			if (flights.size() >= Math.max(1, maxOptions)) {
				break;
			}
		}
		var warnings = new ArrayList<String>();
		warnings.add("Flight search used the first autocomplete matches: " + origin.name() + " (" + origin.id()
				+ ") to " + target.name() + " (" + target.id() + "); confirm locations before booking.");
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
		JsonNode response = client.flightAutocomplete(input);
		JsonNode suggestions = response.path("suggestions");
		if (!suggestions.isArray() || suggestions.isEmpty()) {
			throw new TravelSearchException("No airport or city matched: " + input);
		}
		JsonNode first = suggestions.get(0);
		String id = first.path("id").asText("");
		if (!id.matches("[A-Z]{3}|/[mg]/[A-Za-z0-9_]+")) {
			throw new TravelSearchException("Airport lookup returned no usable identifier for: " + input);
		}
		return new Location(id, first.path("name").asText(id));
	}

	private static String airport(JsonNode airport) {
		return airport.path("id").asText("") + " " + airport.path("time").asText("");
	}

	private record Location(String id, String name) {
	}
}
