# Vacation Planner Agent

Standalone Spring Boot shell app that produces structured JSON vacation plans from natural language requests.

## Included

- Vacation planner agent flow and typed JSON models.
- Stub structured providers for destinations, flights, hotels, and attractions.
- Live-provider adapter placeholders (throwing `UnsupportedOperationException`).
- Unit and flow tests for parsing, itinerary, budget, and JSON output shape.
- Migrated implementation tracker in `VACATION_PLANNER_SPEC.md`.

## Requirements

- Java 21+
- Maven 3.9+ (or use your Maven wrapper if you add one)
- Local Ollama at `http://localhost:11434`
- Available models: `qwen2.5-coder:7b`, `gemma3:4b`

## Run tests

```powershell
Set-Location "C:\Users\shaul\IdeaProjects\embabel-agent-examples\vacation-planner-agent"
mvn test
```

## Run shell

```powershell
Set-Location "C:\Users\shaul\IdeaProjects\embabel-agent-examples\vacation-planner-agent"
mvn spring-boot:run
```

Then in the shell:

```text
x "Plan a trip from New York to Lisbon from 2026-12-10 to 2026-12-14 for 2 travelers with a $3000 budget. We like food and museums."
```

