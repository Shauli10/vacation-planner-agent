# Vacation Planner Agent

Plan a trip in your browser with **flights, stays, attractions, or any combination**. The app
combines structured trip details with SerpApi searches and, where needed, LLM-powered research.

```mermaid
flowchart LR
    A["Enter trip details"] --> B["Choose what to search"]
    B --> C["Flights"]
    B --> D["Stays"]
    B --> E["Attractions"]
    C & D & E --> F["Review results and warnings"]
```

## Get started

**You need:** Java 21+, Maven 3.9+, a [SerpApi](https://serpapi.com/) key, and
[Ollama](https://ollama.com/) running locally at `http://localhost:11434` with `gemma3:4b`
available by default. Alternatively, use the optional OpenAI profile described below. The configured
fact-checker models are `qwen2.5-coder:7b` and `gemma3:4b`.

1. Set the key and start the app from the project directory:

   ```powershell
   $env:SERPAPI_API_KEY = "<your SerpApi key>"
   mvn spring-boot:run
   ```

   For an IntelliJ run configuration, add `SERPAPI_API_KEY` under **Environment variables**.
   Keep the key out of project files and version control.

2. Open **<http://127.0.0.1:8080/>**.
3. Enter your trip details, select at least one search type, and click **Find my Trip**.

The server listens on localhost by default. Results are not saved; keep the page open while the
search runs.

## Plan your trip

| Selection | What you get | What to provide |
|---|---|---|
| Flights | Flight options and displayed prices | Departure city or airport, dates, guests and children's ages |
| Stay | Hotels and vacation rentals | Dates, guests and children's ages |
| Attractions | A relevance-ordered list with source links and available ratings, descriptions and pictures | Dates and guests |

Destination is optional: if omitted, the app researches suggestions. All searches require a
valid date range with return/checkout after departure. Flight searches for children under two
are not currently supported because the app cannot specify lap versus seat. The form validates
input in the browser and the server validates it again.

Departure and destination autocomplete searches a local SQLite index rather than making SerpApi
requests as you type. The index is built from [GeoNames cities5000](https://www.geonames.org/)
(cities with over 5,000 inhabitants and administrative seats; [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/))
and [OurAirports](https://ourairports.com/data/) airport data. Its initial download requires an
internet connection, runs in the background, and is reused across restarts. Until it is ready, or
if the download fails, a status message is shown and you can still type a location manually.
Autocomplete does not guarantee that a later travel search will resolve a city to the same place:
flight searches still use the first provider match. Check the flight and stay warnings.

The local index and downloaded datasets are stored in `.vacation-cache/locations/`. To rebuild
with current data, stop the app, remove that directory, and restart. Configure its path with
`embabel.vacation.locations.cache-dir`.

> **Before booking:** Search results and prices are not verified. Check locations, availability,
> occupancy, taxes, fees, flight details and booking terms at the source. Vacation rentals are
> not necessarily Airbnb listings.

## How it works

```mermaid
flowchart TD
    UI["Browser form"] --> API["POST /api/trips"]
    API --> V{"Valid request?"}
    V -- No --> ERR["Actionable validation errors"]
    V -- Yes --> DEST{"Destination provided?"}
    DEST -- Yes --> SELECT["Use requested destination"]
    DEST -- No --> RESEARCH["SerpApi search + LLM suggestions"]
    RESEARCH --> SELECT
    SELECT --> FLIGHT["Flights: airport lookup + Google Flights"]
    SELECT --> STAY["Stay: destination lookup + Google Hotels + vacation rentals"]
    SELECT --> ACT["Attractions: Maps + LLM with preferences"]
    FLIGHT & STAY & ACT --> PLAN["Results, sources and warnings"]
```

Only selected searches run. Flights and stays run concurrently; within those searches, airport
lookups and the hotel, rental and destination-location requests also run concurrently. Results
appear as each category finishes; the final budget appears when planning completes. A provided destination skips
destination research. Browser form input is structured and does not require an LLM parsing call.
With no preferences, attractions come directly from SerpApi's Google Maps results without an LLM.
With preferences, a preference-aware Maps search supplies candidates that the configured LLM selects
and orders for relevance and suitability. Destination
suggestions also use snippets and the LLM. Searches send relevant trip details to SerpApi. Remote
searches and model inference may still take several minutes.

For Maps attractions, a resolved city center is used to exclude results over **30 km** away by
default. Distances use provider coordinates and are not independently verified. Results with
missing coordinates remain visible with a warning; if the destination cannot be resolved to a city,
the filter is skipped with a warning. A radius is not a city boundary, and country or territory
destinations may not resolve as cities. The same filter applies to preference-based candidates.
Verify locations, opening hours and prices before traveling.

Without preferences the attractions list retains the provider's relevance order; with preferences
the LLM selects and orders Maps candidates. Ratings, review counts, descriptions and thumbnails
are shown when supplied and safe to display; missing details are not invented. Suitability and
relevance are not independently verified. Maps returns only its first page to avoid extra search
charges; a warning notes when more pages are available. Neither path verifies
availability for your travel dates. Pictures are loaded from their source websites, which can see
your browser's request and IP address.

A full budget is shown only when all three search types are selected. It is **illustrative, not a
quote**: unverified flight prices, unverified-location stays and attraction costs are
excluded. For eligible stays, the estimate uses total stay price when available, otherwise nightly
rate times nights. Zero can mean unknown or excluded, not free.

## Understanding stay results

- The app shows up to **100 hotels and 100 vacation rentals** from their respective first
  SerpApi response pages by default. It warns if results exceed the configured limit or more pages
  are available; it does not fetch additional pages automatically.
- Only stays with a valid HTTP(S) property source link are shown. Listings without one are excluded
  before the per-category limit is applied; sample stays in stub mode have no source links.
- Property locations are **unverified**, even if an address is supplied. Results may be outside
  the requested destination; check the address before booking. The app resolves the destination
  using SerpApi's locations database and excludes properties with coordinates farther than **30 km** from its
  center by default. This is a radius, not a city boundary, and depends on provider coordinates.
  Properties without usable coordinates are shown separately with distance unknown. If the
  destination lookup fails or cannot be matched to a city, filtering is skipped and a warning
  is shown. When multiple cities match, the first is used and a warning identifies it; specify a
  region or country to disambiguate. All these stays remain excluded from the budget.
- Prices and availability can change, and SerpApi results may be cached for up to an hour.
  Property source links are not necessarily booking links.

## Configuration

| Setting | Default | Purpose |
|---|---|---|
| `SERPAPI_API_KEY` | Not set | SerpApi credential, supplied as an environment variable |
| `embabel.vacation.providers.mode` | `hybrid` | Real search and local-model research; `stub` provides sample data |
| `embabel.models.default-llm` | `gemma3:4b` | Local model used for research |
| `embabel.vacation.max-hotel-options` | `100` | Maximum results per stay category |
| `embabel.vacation.stay-search-radius-km` | `30` | Maximum straight-line distance from the resolved destination center |
| `embabel.vacation.attraction-search-radius-km` | `30` | Maximum straight-line distance for Google Maps attractions with known coordinates |
| `embabel.vacation.lookup-cache.path` | `.vacation-cache/lookups.sqlite` | Persistent SQLite lookup cache |
| `embabel.vacation.max-flight-options` | `3` | Maximum flight options |
| `embabel.vacation.max-attractions-per-day` | `3` | Legacy API itinerary activity limit; does not limit the attractions list |
| `embabel.vacation.budget.buffer-percent` | `10` | Budget buffer percentage |
| `embabel.agent.platform.llm-operations.prompts.default-timeout` | `240s` | Local inference timeout |

`stub` mode is for demonstrations and tests and needs no search credentials. `live` mode has
separate, unimplemented travel adapters. Neither mode performs bookings. Other defaults are in
`src\main\resources\application.properties`.

### Optional OpenAI model

The `openai` Spring profile selects `gpt-4.1-mini` instead of Ollama for LLM research. Set
`OPENAI_API_KEY` securely in the environment and start the application with
`mvn spring-boot:run -Dspring-boot.run.profiles=openai`, or select the `openai` profile in
IntelliJ. To choose another available model, override `embabel.models.default-llm`.
Trip preferences, traveler details and search evidence used by research are sent to OpenAI;
API usage may incur charges. The profile does not guarantee a response-time limit, and SerpApi
searches still require `SERPAPI_API_KEY`.

### Optional OpenRouter model

The `openrouter` Spring profile uses OpenRouter's OpenAI-compatible chat API instead of the
default Ollama model. Set `OPENROUTER_API_KEY` in the environment and run
`mvn spring-boot:run -Dspring-boot.run.profiles=openrouter`, or select `openrouter` in IntelliJ.
It defaults to `openai/gpt-4.1-mini`; set `OPENROUTER_MODEL` to an OpenRouter model ID to choose
another model. Do not select `openai` and `openrouter` together.

Destination research and preference-based attraction ranking send trip details and search evidence
to OpenRouter and its selected provider. Charges, latency, availability and structured-output
quality vary by model and provider; this profile does not guarantee a response-time limit.
SerpApi remains the search provider and still requires `SERPAPI_API_KEY`. The application does
not calculate OpenRouter model charges; check OpenRouter's usage and pricing.

Airport autocomplete and destination-location lookup results are cached in SQLite for 24 hours,
with at most 10,000 entries. The cache survives restarts, shares concurrent lookups for the same
key within the app, and does not store failed lookups, flight offers or stay offers. The cache
file contains location search terms and provider lookup data; it is ignored by Git. Remove the
file while the app is stopped to clear the cache. Stage timings are written to the application log
for diagnosing slow searches. SQLite is embedded; no database server or Docker is required.

<details>
<summary>Search usage and API behavior</summary>

A complete hybrid plan with a named destination normally uses six SerpApi searches: one
attraction search, two airport lookups, one flight search, and separate hotel and rental
searches, plus one locations lookup. Without a destination, suggestions require an
additional search and LLM call. With no preferences, attractions use Google Maps rather than an
LLM; with preferences, they use one preference-aware Maps search and an LLM, without additional
per-attraction searches. Selecting fewer search types skips
their searches.

Flight searches use the first airport autocomplete matches, identified in warnings. Results show
outbound segments and a displayed round-trip price; verify the return flight and price basis.
Destination recommendations expose `sourceUrls`, attractions expose `sourceUrl`, and property
websites are identified separately as `sourceUrl`. The final plan's `attractions` array and the
streamed `attractions` event's `items` contain the same recommendations. `dailyPlans` remains in
the final API response for legacy consumers but is not shown in the browser or used for activity
costs.

The API returns HTTP 400 with field-specific errors for invalid form requests. Agent-level
validation failures return `status: "VALIDATION_FAILED"`, `validationErrors`, and a null budget;
valid plans have `status: "COMPLETED"`. Missing credentials, search failures and ungrounded
research output appear as warnings rather than silent fallback recommendations.

</details>

## Tests

Run the default suite without Ollama:

```powershell
mvn test
```

## Java quality hooks

The project uses Spotless (Eclipse formatting) and OpenRewrite's
`CommonStaticAnalysis` recipe to fix supported Java static-analysis and code-smell rules.
The recipe library is distributed under the
[Moderne Source Available License](https://docs.moderne.io/licensing/moderne-source-available-license).
These tools do not detect or fix every possible issue.

The hooks require Python 3, Git, Java 21 and Maven. Enable them once per clone:

```powershell
git config --local core.hooksPath .githooks
```

On Unix, ensure `.githooks/pre-commit` and `.githooks/pre-push` are executable.
The first run downloads the Maven plugins and can take several minutes.

- **Pre-commit:** runs OpenRewrite then Spotless on an isolated copy of the index and stages
  fixes only for already-staged Java files. Review the resulting changes. Partially staged Java
  files are rejected to protect unstaged work; stage or separate those changes first.
- **Pre-push:** checks the Java files changed in each pushed ref's final commit against the
  remote tip, without changing your worktree or commits. A new branch, or a remote tip unavailable
  locally, checks all Java files in the pushed commit. If fixes are needed, run the commands below,
  review and commit them, then push again.

Both hooks require the committed/staged `pom.xml` to contain the plugin configuration. They
compile the project but skip tests; run the test suite separately. For a manual full-project fix:

```powershell
mvn -DskipTests rewrite:run spotless:apply
```

To run the hook safety tests, use `python -m unittest discover -s src\test\python`.

<details>
<summary>Real-model and live-search evaluations</summary>

The opt-in parsing evaluation uses the configured model:

```powershell
$env:RUN_LLM_EVALS = "true"
mvn test "-Dtest=TripRequestParserEvalTest"
Remove-Item Env:\RUN_LLM_EVALS
```

`WebTravelResearchEvalTest` uses the configured LLM with fixed search-response fixtures.
`HybridPlanLiveTest` uses the configured LLM and SerpApi, requiring the key and incurring search
usage:

```powershell
$env:RUN_LLM_EVALS = "true"
mvn test "-Dtest=HybridPlanLiveTest"
Remove-Item Env:\RUN_LLM_EVALS
```

</details>

See [VACATION_PLANNER_SPEC.md](VACATION_PLANNER_SPEC.md) for the implementation tracker.
