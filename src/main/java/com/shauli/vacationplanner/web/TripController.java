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
package com.shauli.vacationplanner.web;

import java.io.IOException;
import java.io.OutputStream;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.embabel.agent.core.AgentPlatform;
import com.embabel.agent.core.ProcessOptions;
import com.embabel.agent.domain.io.UserInput;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shauli.vacationplanner.TripProgress;
import com.shauli.vacationplanner.model.VacationPlanModels.TripPlan;
import com.shauli.vacationplanner.model.VacationPlanModels.TripRequest;
import com.shauli.vacationplanner.model.VacationPlanModels.ValidationError;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

@RestController
public class TripController {
	private static final Logger log = LoggerFactory.getLogger(TripController.class);
	private final AgentPlatform platform;
	private final ObjectMapper json = Jackson2ObjectMapperBuilder.json().build();

	public TripController(AgentPlatform platform) {
		this.platform = platform;
	}

	public record FormRequest(String origin, String destination, LocalDate startDate, LocalDate endDate, Integer adults,
			Integer children, List<Integer> childrenAges, Double budgetMax, String currency, String preferences,
			boolean directFlights, Boolean searchFlights, Boolean searchStay, Boolean searchAttractions,
			Integer departureDaysBefore, Integer departureDaysAfter, Integer returnDaysBefore, Integer returnDaysAfter,
			com.shauli.vacationplanner.model.VacationPlanModels.LoyaltyPreferences loyalty) {
		public FormRequest(String origin, String destination, LocalDate startDate, LocalDate endDate, Integer adults,
				Integer children, List<Integer> childrenAges, Double budgetMax, String currency, String preferences,
				boolean directFlights, Boolean searchFlights, Boolean searchStay, Boolean searchAttractions,
				Integer departureDaysBefore, Integer departureDaysAfter, Integer returnDaysBefore,
				Integer returnDaysAfter) {
			this(origin, destination, startDate, endDate, adults, children, childrenAges, budgetMax, currency,
					preferences, directFlights, searchFlights, searchStay, searchAttractions, departureDaysBefore,
					departureDaysAfter, returnDaysBefore, returnDaysAfter, null);
		}
		public FormRequest(String origin, String destination, LocalDate startDate, LocalDate endDate, Integer adults,
				Integer children, List<Integer> childrenAges, Double budgetMax, String currency, String preferences,
				boolean directFlights, Boolean searchFlights, Boolean searchStay, Boolean searchAttractions) {
			this(origin, destination, startDate, endDate, adults, children, childrenAges, budgetMax, currency,
					preferences, directFlights, searchFlights, searchStay, searchAttractions, null, null, null, null);
		}
		public FormRequest(String origin, String destination, LocalDate startDate, LocalDate endDate, Integer adults,
				Integer children, List<Integer> childrenAges, Double budgetMax, String currency, String preferences,
				boolean directFlights) {
			this(origin, destination, startDate, endDate, adults, children, childrenAges, budgetMax, currency,
					preferences, directFlights, true, true, true);
		}
	}

	public record ApiError(String message, List<ValidationError> validationErrors) {
	}

	@PostMapping("/api/trips")
	public ResponseEntity<?> createTrip(@RequestBody FormRequest form) {
		var errors = validate(form);
		if (!errors.isEmpty()) {
			return ResponseEntity.badRequest().body(new ApiError("Please correct the trip details.", errors));
		}
		return ResponseEntity.ok(runTrip(form, null));
	}

	@PostMapping(value = "/api/trips/stream", produces = "application/x-ndjson")
	public ResponseEntity<StreamingResponseBody> streamTrip(@RequestBody FormRequest form) {
		var errors = validate(form);
		if (!errors.isEmpty()) {
			return ResponseEntity.badRequest().contentType(MediaType.APPLICATION_JSON)
					.body(output -> json.writeValue(output, new ApiError("Please correct the trip details.", errors)));
		}
		StreamingResponseBody stream = output -> {
			TripProgress progress = (type, value) -> sendEvent(output, type, value);
			try {
				sendEvent(output, "complete", runTrip(form, progress));
			} catch (RuntimeException ex) {
				log.error("Trip planning failed", ex);
				sendEvent(output, "error", "Trip planning failed. Check the application logs and try again.");
			}
		};
		return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/x-ndjson")).body(stream);
	}

	private void sendEvent(OutputStream output, String type, Object value) {
		synchronized (output) {
			try {
				output.write(json.writeValueAsBytes(Map.of("type", type, "value", value)));
				output.write('\n');
				output.flush();
			} catch (IOException ex) {
				log.warn("Could not send trip progress: {}", ex.getMessage());
			}
		}
	}

	private TripPlan runTrip(FormRequest form, TripProgress progress) {
		int travelers = form.adults() + form.children();
		boolean legacy = form.searchFlights() == null && form.searchStay() == null && form.searchAttractions() == null;
		var request = new TripRequest(blankToNull(form.origin()), blankToNull(form.destination()), form.startDate(),
				form.endDate(), travelers, form.children() > 0 ? "family" : travelers == 1 ? "solo" : "group",
				form.budgetMax() == null ? 0 : form.budgetMax() * 0.8, form.budgetMax() == null ? 0 : form.budgetMax(),
				form.currency().toUpperCase(),
				blankToNull(form.preferences()) == null ? List.of() : List.of(form.preferences().trim()),
				form.directFlights() ? List.of("direct flights only") : List.of(), form.adults(), form.children(),
				form.childrenAges(), legacy || Boolean.TRUE.equals(form.searchFlights()),
				legacy || Boolean.TRUE.equals(form.searchStay()),
				legacy || Boolean.TRUE.equals(form.searchAttractions()), days(form.departureDaysBefore()),
				days(form.departureDaysAfter()), days(form.returnDaysBefore()), days(form.returnDaysAfter()));
		String summary = "Trip" + (request.origin() == null ? "" : " from " + request.origin()) + " to "
				+ (request.destination() == null ? "a suggested destination" : request.destination()) + ", "
				+ request.startDate() + " to " + request.endDate() + ", " + request.adults() + " adults and "
				+ request.children() + " children.";
		var agent = platform.agents().stream().filter(candidate -> "VacationPlannerAgent".equals(candidate.getName()))
				.findFirst().orElseThrow(() -> new IllegalStateException("Vacation planner agent is not deployed"));
		var inputs = new java.util.HashMap<String, Object>();
		inputs.put("input", new UserInput(summary));
		inputs.put("request", request);
		if (request.searchStay() && form.loyalty() != null) {
			inputs.put("loyalty", form.loyalty());
		}
		if (progress != null) {
			inputs.put("progress", progress);
		}
		var process = platform.runAgentFrom(agent, new ProcessOptions(), inputs);
		return process.resultOfType(TripPlan.class);
	}

	static List<ValidationError> validate(FormRequest form) {
		var errors = new ArrayList<ValidationError>();
		boolean legacy = form.searchFlights() == null && form.searchStay() == null && form.searchAttractions() == null;
		boolean flights = legacy || Boolean.TRUE.equals(form.searchFlights());
		if (!legacy && !flights && !Boolean.TRUE.equals(form.searchStay())
				&& !Boolean.TRUE.equals(form.searchAttractions())) {
			errors.add(new ValidationError("searchTypes", "Select at least one of flights, stay or attractions."));
		}
		if ((flights && blankToNull(form.origin()) == null)
				|| (form.origin() != null && form.origin().length() > 120)) {
			errors.add(new ValidationError("origin", "Enter a departure city or airport (up to 120 characters)."));
		}
		if (form.destination() != null && form.destination().length() > 120) {
			errors.add(new ValidationError("destination", "Use at most 120 characters."));
		}
		if (form.startDate() == null || form.startDate().isBefore(LocalDate.now())) {
			errors.add(new ValidationError("startDate", "Choose today or a future departure date."));
		}
		if (form.endDate() == null || form.startDate() != null && !form.endDate().isAfter(form.startDate())) {
			errors.add(new ValidationError("endDate", "Choose a return date after departure."));
		} else if (form.startDate() != null && ChronoUnit.DAYS.between(form.startDate(), form.endDate()) > 365) {
			errors.add(new ValidationError("endDate", "Trips cannot exceed 365 days."));
		}
		if (form.adults() == null || form.adults() < 1 || form.adults() > 9) {
			errors.add(new ValidationError("adults", "Enter between 1 and 9 adults."));
		}
		if (form.children() == null || form.children() < 0 || form.children() > 8) {
			errors.add(new ValidationError("children", "Enter between 0 and 8 children."));
		}
		if (form.adults() != null && form.children() != null && form.adults() + form.children() > 9) {
			errors.add(new ValidationError("children", "A maximum of 9 travelers can be searched."));
		}
		boolean stays = legacy || Boolean.TRUE.equals(form.searchStay());
		if ((flights || stays) && (form.childrenAges() == null || form.children() == null
				|| form.childrenAges().size() != form.children()
				|| form.childrenAges().stream().anyMatch(age -> age == null || age < 0 || age > 17))) {
			errors.add(new ValidationError("childrenAges", "Enter an age from 0 to 17 for every child."));
		} else if (flights && form.childrenAges() != null && form.childrenAges().stream().anyMatch(age -> age < 2)) {
			errors.add(
					new ValidationError("childrenAges", "Flight searches for children under 2 are not supported yet."));
		}
		if (form.budgetMax() != null
				&& (!Double.isFinite(form.budgetMax()) || form.budgetMax() <= 0 || form.budgetMax() > 1_000_000_000)) {
			errors.add(new ValidationError("budgetMax", "Enter a budget greater than zero."));
		}
		if (form.currency() == null || !form.currency().matches("[A-Za-z]{3}")) {
			errors.add(new ValidationError("currency", "Enter a three-letter currency code."));
		}
		if (form.preferences() != null && form.preferences().length() > 1000) {
			errors.add(new ValidationError("preferences", "Use at most 1000 characters."));
		}
		if (form.loyalty() != null && !com.shauli.vacationplanner.support.LoyaltyAdvisor.valid(form.loyalty())) {
			errors.add(new ValidationError("loyalty",
					"Select supported loyalty programs and enter whole point balances between 0 and 1,000,000,000."));
		}
		for (Integer flexibility : new Integer[]{form.departureDaysBefore(), form.departureDaysAfter(),
				form.returnDaysBefore(), form.returnDaysAfter()}) {
			if (flexibility != null && (flexibility < 0 || flexibility > 2)) {
				errors.add(new ValidationError("flightDateFlexibility",
						"Flight flexibility must be between 0 and 2 days in each direction."));
				break;
			}
		}
		return errors;
	}

	private static int days(Integer value) {
		return value == null ? 0 : value;
	}

	private static String blankToNull(String value) {
		return value == null || value.isBlank() ? null : value.trim();
	}

	@ExceptionHandler(HttpMessageNotReadableException.class)
	ResponseEntity<ApiError> invalidJson(HttpMessageNotReadableException ex) {
		return ResponseEntity.badRequest().body(new ApiError("Invalid request or date format.", List.of()));
	}

	@ExceptionHandler(Exception.class)
	ResponseEntity<ApiError> failure(Exception ex) {
		log.error("Trip planning failed", ex);
		return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
				.body(new ApiError("Trip planning failed. Check the application logs and try again.", List.of()));
	}
}
