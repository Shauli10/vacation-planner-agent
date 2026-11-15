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
package com.shauli.vacationplanner.provider.live;

import com.shauli.vacationplanner.model.VacationPlanModels;
import com.shauli.vacationplanner.provider.VacationProviders;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@ConditionalOnProperty(name = "embabel.vacation.providers.mode", havingValue = "live")
public class LiveFlightsProvider implements VacationProviders.FlightsProvider {

    @Override
    public List<VacationPlanModels.FlightOption> findFlights(
            VacationPlanModels.TripRequest request,
            VacationPlanModels.DestinationOption destination,
            int maxOptions
    ) {
        throw new UnsupportedOperationException("Live flights API adapter is not configured yet");
    }
}

