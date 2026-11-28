# Vacation Planner Agent Spec (v1)

Implementation tracker for the new Java Vacation Planner agent.

## Completion rule

- Mark an item as complete only after it is both **implemented** and **tested**.
- Use `[x]` only when code + tests are done and passing for that item.

## 1) Scope

- [x] Build a new Java standalone Spring Boot agent project.
- [x] Run a local browser interface.
- [x] Accept structured trip details and freeform preferences.
- [x] Use web search for destination/attraction research with typed, source-linked outputs; retain typed travel providers for offers.
- [x] Return a structured JSON trip plan.

## 2) Non-goals (v1)

- [x] No MCP export/server mode in v1.
- [x] Use SerpApi search snippets for research; no direct HTML scraping.
- [x] No booking transactions (read-only planning only).
- [x] No user accounts or persistence.

## 3) User outcome

- [x] Recommend destination(s) when destination is omitted.
- [x] Provide flight options.
- [x] Provide hotel options.
- [x] Provide day-by-day itinerary.
- [x] Provide budget estimate.
- [x] Include assumptions and caveats.
- [x] Return all output in strict structured JSON.

## 4) Agent contract

### 4.1 Input

- [x] Entry input is `UserInput` (natural language).
- [x] Internal normalized input model is `TripRequest`.

### 4.2 Output

- [x] Final output model is `TripPlan`.
- [x] `TripPlan` serializes to a stable JSON shape.
- [x] No markdown-only final output.

## 5) Structured domain models (v1)

- [x] Add `TripRequest` model with fields:
  - `origin`
  - `destination` (optional)
  - `startDate`, `endDate`
  - `travelers` (count + profile)
  - `budget` (`min`, `max`, `currency`)
  - `preferences[]`
  - `constraints[]`
- [x] Add `DestinationOption` model (`name`, `country`, `reason`, `estimatedDailyCost`).
- [x] Add `FlightOption` model (`carrier`, `price`, `currency`, `departure`, `arrival`, `stops`, `bookingUrl`).
- [x] Add `HotelOption` model (`name`, `nightlyRate`, `currency`, `rating`, `locationSummary`, `bookingUrl`).
- [x] Add `AttractionOption` model (`name`, `category`, `priceEstimate`, `durationHours`, `sourceUrl`).
- [x] Add `DailyPlan` model (`date`, `activities[]`, `notes`).
- [x] Add `BudgetBreakdown` model (`flights`, `lodging`, `activities`, `food`, `transport`, `buffer`, `total`).
- [x] Add `TripPlan` model with fields:
  - `requestSummary`
  - `destinationOptions[]`
  - `selectedDestination`
  - `flights[]`
  - `hotels[]`
  - `dailyPlans[]`
  - `budget`
  - `assumptions[]`
  - `warnings[]`
  - `generatedAt`
  - `status` and `validationErrors[]`

## 6) Workflow / actions

- [x] Implement `extractTripRequest(UserInput) -> TripRequest`.
- [x] Implement `validateTripRequest(TripRequest) -> TripRequestValidationResult`.
- [x] Return structured validation feedback when required fields are missing.
- [x] Implement `resolveDestinationOptions(...) -> DestinationOption[]`.
- [x] Implement `fetchFlightOptions(...) -> FlightOption[]`.
- [x] Implement `fetchHotelOptions(...) -> HotelOption[]`.
- [x] Implement `fetchAttractions(...) -> AttractionOption[]`.
- [x] Implement `buildDailyPlans(...) -> DailyPlan[]`.
- [x] Implement `calculateBudget(...) -> BudgetBreakdown`.
- [x] Implement `planTrip(...) -> TripPlan` as the goal action, checking validation before running planning steps.

## 7) Integrations (structured APIs only)

- [x] Define `FlightsProvider` interface.
- [x] Define `HotelsProvider` interface.
- [x] Define `AttractionsProvider` interface.
- [x] Define `DestinationInsightProvider` interface.
- [x] Ensure provider layer uses typed DTOs only.
- [x] Ensure no unstructured HTML scraping in provider layer.

## 8) API provider strategy (v1)

- [x] Implement deterministic stub providers for local dev/tests.
- [x] Support optional live adapters behind config flags.
- [x] Keep provider choice switchable without code changes.

## 9) Configuration keys

- [x] Support `embabel.vacation.providers.mode=stub|hybrid|live` (hybrid is the default).
- [x] Read SerpApi credentials from `SERPAPI_API_KEY`; never store credentials in the repository.
- [x] Hybrid mode searches Google Flights, Google Hotels and vacation rentals through SerpApi; prices and availability require verification.
- [x] Return up to `embabel.vacation.max-hotel-options` results per category from the first page (default 100), warning when results are capped or more pages are available. Mark property locations unverified and exclude them from the budget.
- [x] Resolve the stay destination via SerpApi locations and exclude results beyond `embabel.vacation.stay-search-radius-km` (default 30 km). Show unknown distances separately and warn if the destination cannot be resolved.
- [x] Add/validate `embabel.vacation.default-currency`.
- [x] Add/validate `embabel.vacation.max-flight-options`.
- [x] Add/validate `embabel.vacation.max-hotel-options`.
- [x] Add/validate `embabel.vacation.max-attractions-per-day`.
- [x] Add/validate `embabel.vacation.budget.buffer-percent`.
- [x] Add provider endpoint/key config keys:
  - `embabel.vacation.providers.flights.base-url`
  - `embabel.vacation.providers.flights.api-key`
  - `embabel.vacation.providers.hotels.base-url`
  - `embabel.vacation.providers.hotels.api-key`

## 10) Error handling contract

- [x] Return `TripPlan` with `warnings[]` on partial failures when possible.
- [x] Use empty arrays for unavailable optional components.
- [x] Include explicit assumptions when data is inferred.
- [x] For hard validation failures, return a structured validation error shape.
- [x] Require origin for flights and a date range with an end after the start; return actionable field errors
  and a null budget before research when validation fails.
- [x] Allow any combination of flights, stays and attractions, skipping unselected searches.

## 11) Testing requirements

- [x] Unit test request extraction.
- [x] Unit test budget calculation.
- [x] Unit test itinerary constraints (`max-attractions-per-day`).
- [x] Test DTO mapping for provider adapters.
- [x] Agent flow happy-path test in stub mode.
- [x] Agent flow partial-provider-failure test.
- [x] Agent flow missing-required-fields test.
- [x] JSON shape test for required `TripPlan` keys.

## 12) Acceptance criteria (v1)

- [x] The browser submits a request and displays a `TripPlan`.
- [x] Core execution path does not require web-search tool groups.
- [x] External data is obtained through typed provider interfaces.
- [x] At least one end-to-end automated test passes in stub mode.

## 13) Current decisions (locked)

- [x] Agent idea: Vacation Planner.
- [x] Runtime mode: local browser interface.
- [x] Data source policy: Source-linked web research plus typed travel providers; label sample offers explicitly.
- [x] Output format: Structured JSON.
