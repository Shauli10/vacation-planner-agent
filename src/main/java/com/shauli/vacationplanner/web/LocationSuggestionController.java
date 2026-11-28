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

import com.shauli.vacationplanner.location.LocationIndex;
import com.shauli.vacationplanner.model.VacationPlanModels.ValidationError;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.sql.SQLException;
import java.util.List;
import java.util.Locale;

/**
 * Offline autocomplete for origin/destination fields, served only from the
 * local location index.
 */
@RestController
public class LocationSuggestionController {
	static final int MAX_QUERY_LENGTH = 120;
	private static final Logger log = LoggerFactory.getLogger(LocationSuggestionController.class);
	private final LocationIndex index;

	public LocationSuggestionController(LocationIndex index) {
		this.index = index;
	}

	public record LocationIndexError(String status, String message) {
	}

	@GetMapping("/api/location-suggestions")
	public ResponseEntity<?> suggest(@RequestParam(required = false) String query,
			@RequestParam(required = false) String type) {
		LocationIndex.Type parsedType = parseType(type);
		if (parsedType == null) {
			return badRequest("type", "Use type=origin or type=destination.");
		}
		if (query == null) {
			return badRequest("query", "Enter a query.");
		}
		if (query.length() > MAX_QUERY_LENGTH) {
			return badRequest("query", "Use at most " + MAX_QUERY_LENGTH + " characters.");
		}
		if (query.trim().length() < LocationIndex.MIN_QUERY_LENGTH) {
			return ResponseEntity.ok(List.of());
		}
		var status = index.status();
		if (status.state() != LocationIndex.State.READY) {
			var response = ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).header("X-Location-Index-Status",
					status.state().name());
			if (status.retryAfter() != null) {
				response.header(HttpHeaders.RETRY_AFTER, String.valueOf(Math.max(1, status.retryAfter().toSeconds())));
			}
			return response.body(new LocationIndexError(status.state().name(), status.message()));
		}
		try {
			return ResponseEntity.ok().header("X-Location-Index-Status", status.state().name())
					.header("X-Data-Attribution", LocationIndex.ATTRIBUTION).body(index.suggest(query, parsedType));
		} catch (SQLException | RuntimeException ex) {
			log.error("Location suggestion lookup failed", ex);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(new LocationIndexError("ERROR", "Location suggestions failed. Check the application logs."));
		}
	}

	private static LocationIndex.Type parseType(String type) {
		if (type == null) {
			return null;
		}
		return switch (type.trim().toLowerCase(Locale.ROOT)) {
			case "origin" -> LocationIndex.Type.ORIGIN;
			case "destination" -> LocationIndex.Type.DESTINATION;
			default -> null;
		};
	}

	private static ResponseEntity<TripController.ApiError> badRequest(String field, String message) {
		return ResponseEntity.badRequest().body(new TripController.ApiError("Invalid location suggestion request.",
				List.of(new ValidationError(field, message))));
	}
}