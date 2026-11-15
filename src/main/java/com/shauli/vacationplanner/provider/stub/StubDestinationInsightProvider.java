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
package com.shauli.vacationplanner.provider.stub;

import com.shauli.vacationplanner.model.VacationPlanModels;
import com.shauli.vacationplanner.provider.VacationProviders;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

@Component
@ConditionalOnProperty(name = "embabel.vacation.providers.mode", havingValue = "stub", matchIfMissing = true)
public class StubDestinationInsightProvider implements VacationProviders.DestinationInsightProvider {

    @Override
    public List<VacationPlanModels.DestinationOption> suggestDestinations(VacationPlanModels.TripRequest request) {
        if (request.destination() != null && !request.destination().isBlank()) {
            return List.of(new VacationPlanModels.DestinationOption(
                    request.destination().trim(),
                    "Unknown",
                    "User supplied destination",
                    estimateDailyCost(request)
            ));
        }

        var options = new ArrayList<VacationPlanModels.DestinationOption>();
        options.add(new VacationPlanModels.DestinationOption("Lisbon", "Portugal", "Good balance of cost, food, and walkable neighborhoods", estimateDailyCost(request)));
        options.add(new VacationPlanModels.DestinationOption("Valencia", "Spain", "Strong food and culture mix with moderate prices", estimateDailyCost(request) * 1.05));
        options.add(new VacationPlanModels.DestinationOption("Prague", "Czechia", "Historic attractions with relatively affordable lodging", estimateDailyCost(request) * 0.95));
        return options;
    }

    private static double estimateDailyCost(VacationPlanModels.TripRequest request) {
        if (request.budgetMax() <= 0 || request.travelers() <= 0 || request.startDate() == null || request.endDate() == null) {
            return 220.0;
        }
        int days = (int) Math.max(1, ChronoUnit.DAYS.between(request.startDate(), request.endDate()) + 1);
        double perTraveler = request.budgetMax() / Math.max(1.0, request.travelers() * days);
        return Math.max(80.0, perTraveler);
    }
}

