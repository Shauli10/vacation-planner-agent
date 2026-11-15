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

import java.util.List;
import java.util.stream.IntStream;

@Component
@ConditionalOnProperty(name = "embabel.vacation.providers.mode", havingValue = "stub", matchIfMissing = true)
public class StubFlightsProvider implements VacationProviders.FlightsProvider {

    @Override
    public List<VacationPlanModels.FlightOption> findFlights(
            VacationPlanModels.TripRequest request,
            VacationPlanModels.DestinationOption destination,
            int maxOptions
    ) {
        double base = request.budgetMax() > 0 ? Math.max(180, request.budgetMax() * 0.18) : 420;
        int count = Math.max(1, maxOptions);
        return IntStream.range(0, count)
                .mapToObj(i -> new VacationPlanModels.FlightOption(
                        i % 2 == 0 ? "SkyBridge" : "AeroWay",
                        base + (i * 65),
                        request.currency(),
                        request.origin() + " 08:3" + i,
                        destination.name() + " 14:1" + i,
                        i % 2,
                        "https://api.example/flights/offer-" + (i + 1)
                ))
                .toList();
    }
}

