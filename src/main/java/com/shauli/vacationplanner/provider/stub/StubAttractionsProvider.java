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

@Component
@ConditionalOnProperty(name = "embabel.vacation.providers.mode", havingValue = "stub", matchIfMissing = true)
public class StubAttractionsProvider implements VacationProviders.AttractionsProvider {

    @Override
    public List<VacationPlanModels.AttractionOption> findAttractions(
            VacationPlanModels.TripRequest request,
            VacationPlanModels.DestinationOption destination
    ) {
        return List.of(
                new VacationPlanModels.AttractionOption("Historic City Center Walk", "culture", 0, 2.0, "https://api.example/attractions/walk"),
                new VacationPlanModels.AttractionOption("Local Food Market Tour", "food", 35, 2.5, "https://api.example/attractions/food"),
                new VacationPlanModels.AttractionOption("Museum Pass", "museum", 28, 3.0, "https://api.example/attractions/museum"),
                new VacationPlanModels.AttractionOption("Sunset Viewpoint", "nature", 0, 1.5, "https://api.example/attractions/viewpoint"),
                new VacationPlanModels.AttractionOption("River Cruise", "leisure", 45, 2.0, "https://api.example/attractions/cruise"),
                new VacationPlanModels.AttractionOption("Street Art District", "culture", 0, 2.0, "https://api.example/attractions/art")
        );
    }
}

