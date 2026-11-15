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
package com.shauli.vacationplanner.support;

import com.shauli.vacationplanner.VacationPlannerProperties;
import com.shauli.vacationplanner.model.VacationPlanModels;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class TripRequestParser {

    private static final Pattern DATE_PATTERN = Pattern.compile("(\\d{4}-\\d{2}-\\d{2})");
    private static final Pattern FROM_TO_PATTERN = Pattern.compile("(?i)from\\s+([a-zA-Z][a-zA-Z\\s-]{1,40}?)\\s+to\\s+([a-zA-Z][a-zA-Z\\s-]{1,40}?)(?=$|\\s+for|\\s+on|\\s+from|\\s+between|\\s+with|,|\\.)");
    private static final Pattern TO_PATTERN = Pattern.compile("(?i)(?:to|in)\\s+([a-zA-Z][a-zA-Z\\s-]{1,40})(?:$|\\s+for|\\s+on|\\s+from|\\s+between|,|\\.)");
    private static final Pattern TRAVELERS_PATTERN = Pattern.compile("(?i)(\\d+)\\s+(?:traveler|travelers|people|adults?)");
    private static final Pattern BUDGET_DOLLAR_PATTERN = Pattern.compile("\\$(\\d+(?:\\.\\d+)?)");
    private static final Pattern BUDGET_CURRENCY_PATTERN = Pattern.compile("(?i)(\\d+(?:\\.\\d+)?)\\s*(USD|EUR|GBP)");

    private final VacationPlannerProperties properties;

    public TripRequestParser(VacationPlannerProperties properties) {
        this.properties = properties;
    }

    public VacationPlanModels.TripRequest parse(String input) {
        String normalized = input == null ? "" : input.trim();

        String origin = null;
        String destination = null;
        Matcher fromTo = FROM_TO_PATTERN.matcher(normalized);
        if (fromTo.find()) {
            origin = normalizePlace(fromTo.group(1));
            destination = normalizePlace(fromTo.group(2));
        }

        if (destination == null) {
            Matcher toOnly = TO_PATTERN.matcher(normalized);
            if (toOnly.find()) {
                destination = normalizePlace(toOnly.group(1));
            }
        }

        List<LocalDate> dates = extractDates(normalized);
        LocalDate startDate = dates.size() > 0 ? dates.get(0) : null;
        LocalDate endDate = dates.size() > 1 ? dates.get(1) : null;

        int travelers = 1;
        Matcher travelerMatcher = TRAVELERS_PATTERN.matcher(normalized);
        if (travelerMatcher.find()) {
            travelers = Integer.parseInt(travelerMatcher.group(1));
        }

        String profile = detectTravelerProfile(normalized);
        BudgetParse budget = parseBudget(normalized);

        return new VacationPlanModels.TripRequest(
                origin,
                destination,
                startDate,
                endDate,
                travelers,
                profile,
                budget.min,
                budget.max,
                budget.currency,
                extractPreferences(normalized),
                extractConstraints(normalized)
        );
    }

    private List<LocalDate> extractDates(String input) {
        Matcher matcher = DATE_PATTERN.matcher(input);
        var dates = new ArrayList<LocalDate>();
        while (matcher.find()) {
            dates.add(LocalDate.parse(matcher.group(1)));
        }
        return dates;
    }

    private BudgetParse parseBudget(String input) {
        Matcher dollar = BUDGET_DOLLAR_PATTERN.matcher(input);
        if (dollar.find()) {
            double max = Double.parseDouble(dollar.group(1));
            return new BudgetParse(max * 0.8, max, "USD");
        }

        Matcher coded = BUDGET_CURRENCY_PATTERN.matcher(input);
        if (coded.find()) {
            double max = Double.parseDouble(coded.group(1));
            return new BudgetParse(max * 0.8, max, coded.group(2).toUpperCase(Locale.ROOT));
        }

        return new BudgetParse(0, 0, properties.getDefaultCurrency());
    }

    private static String detectTravelerProfile(String input) {
        String lower = input.toLowerCase(Locale.ROOT);
        if (lower.contains("family") || lower.contains("kids") || lower.contains("children")) {
            return "family";
        }
        if (lower.contains("couple") || lower.contains("honeymoon")) {
            return "couple";
        }
        if (lower.contains("friends") || lower.contains("group")) {
            return "group";
        }
        return "solo";
    }

    private static List<String> extractPreferences(String input) {
        String lower = input.toLowerCase(Locale.ROOT);
        var prefs = new ArrayList<String>();
        addIfPresent(lower, prefs, "food");
        addIfPresent(lower, prefs, "museum");
        addIfPresent(lower, prefs, "nightlife");
        addIfPresent(lower, prefs, "nature");
        addIfPresent(lower, prefs, "shopping");
        addIfPresent(lower, prefs, "beach");
        return prefs;
    }

    private static List<String> extractConstraints(String input) {
        String lower = input.toLowerCase(Locale.ROOT);
        var constraints = new ArrayList<String>();
        addIfPresent(lower, constraints, "direct flights only");
        addIfPresent(lower, constraints, "kid-friendly");
        addIfPresent(lower, constraints, "low walking");
        addIfPresent(lower, constraints, "visa-free");
        return constraints;
    }

    private static void addIfPresent(String lower, List<String> target, String token) {
        if (lower.contains(token)) {
            target.add(token);
        }
    }

    private static String normalizePlace(String value) {
        if (value == null) {
            return null;
        }
        return value.trim().replaceAll("\\s+", " ");
    }

    private record BudgetParse(double min, double max, String currency) {
    }
}

