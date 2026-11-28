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
package com.shauli.vacationplanner.provider;

import com.shauli.vacationplanner.model.VacationPlanModels;

import java.util.List;

public final class VacationProviders {

	private VacationProviders() {
	}

	public interface DestinationInsightProvider {
		default boolean isSampleData() {
			return false;
		}

		List<VacationPlanModels.DestinationOption> suggestDestinations(VacationPlanModels.TripRequest request);
	}

	public interface FlightsProvider {
		default boolean isSampleData() {
			return false;
		}

		List<VacationPlanModels.FlightOption> findFlights(VacationPlanModels.TripRequest request,
				VacationPlanModels.DestinationOption destination, int maxOptions);

		default VacationPlanModels.FlightOptions searchFlights(VacationPlanModels.TripRequest request,
				VacationPlanModels.DestinationOption destination, int maxOptions) {
			return new VacationPlanModels.FlightOptions(findFlights(request, destination, maxOptions));
		}
	}

	public interface HotelsProvider {
		default boolean isSampleData() {
			return false;
		}

		List<VacationPlanModels.HotelOption> findHotels(VacationPlanModels.TripRequest request,
				VacationPlanModels.DestinationOption destination, int maxOptions);

		default VacationPlanModels.HotelOptions searchHotels(VacationPlanModels.TripRequest request,
				VacationPlanModels.DestinationOption destination, int maxOptions) {
			return new VacationPlanModels.HotelOptions(findHotels(request, destination, maxOptions));
		}
	}

	public interface AttractionsProvider {
		default boolean isSampleData() {
			return false;
		}

		List<VacationPlanModels.AttractionOption> findAttractions(VacationPlanModels.TripRequest request,
				VacationPlanModels.DestinationOption destination);
	}
}
