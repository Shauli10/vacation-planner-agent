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
package com.shauli.vacationplanner.location;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.sqlite.SQLiteConfig;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.text.Normalizer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

/**
 * Local, offline city and airport index backed by SQLite. Datasets are
 * downloaded once from fixed URLs into the cache directory and indexed in the
 * background; lookups never touch the network.
 */
@Component
public class LocationIndex implements DisposableBean {
	public static final int MAX_RESULTS = 10;
	public static final int MIN_QUERY_LENGTH = 2;
	public static final String ATTRIBUTION = "City data: GeoNames (https://www.geonames.org), licensed CC BY 4.0. "
			+ "Airport data: OurAirports (https://ourairports.com/data/), public domain.";
	static final int SCHEMA_VERSION = 2;
	static final Dataset COUNTRIES = new Dataset("countryInfo.txt",
			URI.create("https://download.geonames.org/export/dump/countryInfo.txt"));
	static final Dataset ADMIN1 = new Dataset("admin1CodesASCII.txt",
			URI.create("https://download.geonames.org/export/dump/admin1CodesASCII.txt"));
	static final Dataset CITIES = new Dataset("cities5000.zip",
			URI.create("https://download.geonames.org/export/dump/cities5000.zip"));
	static final Dataset AIRPORTS = new Dataset("airports.csv",
			URI.create("https://davidmegginson.github.io/ourairports-data/airports.csv"));
	static final List<Dataset> DATASETS = List.of(COUNTRIES, ADMIN1, CITIES, AIRPORTS);

	private static final Logger log = LoggerFactory.getLogger(LocationIndex.class);
	private static final Pattern IATA = Pattern.compile("[A-Z]{3}");
	private static final Set<String> AIRPORT_TYPES = Set.of("large_airport", "medium_airport", "small_airport",
			"seaplane_base");
	private static final String MAX_CHAR = new String(Character.toChars(Character.MAX_CODE_POINT));

	public enum State {
		LOADING, READY, FAILED, DISABLED
	}

	public record Status(State state, String message, Duration retryAfter) {
	}

	public record Suggestion(String value, String label) {
	}

	public enum Type {
		ORIGIN, DESTINATION
	}

	record Dataset(String fileName, URI uri) {
	}

	private final Path directory;
	private final Path database;
	private final DatasetFetcher fetcher;
	private final Duration retryBackoff;
	private final Clock clock;
	private final ExecutorService executor = Executors
			.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("location-index-builder").factory());
	private final Object lock = new Object();
	private volatile Status status;
	private Instant failedAt;
	private Future<?> build;

	@Autowired
	public LocationIndex(@Value("${embabel.vacation.locations.cache-dir:.vacation-cache/locations}") String directory,
			@Value("${embabel.vacation.locations.auto-download:true}") boolean autoDownload,
			@Value("${embabel.vacation.locations.retry-backoff:PT5M}") Duration retryBackoff) {
		this(Path.of(directory), new HttpDatasetFetcher(), autoDownload, retryBackoff, Clock.systemUTC());
	}

	LocationIndex(Path directory, DatasetFetcher fetcher, boolean autoDownload, Duration retryBackoff, Clock clock) {
		this.directory = directory.toAbsolutePath();
		this.database = this.directory.resolve("locations.sqlite");
		this.fetcher = fetcher;
		this.retryBackoff = retryBackoff;
		this.clock = clock;
		if (isComplete(database)) {
			status = new Status(State.READY, "Location suggestions are ready.", null);
		} else if (autoDownload) {
			status = loading();
		} else {
			status = new Status(State.DISABLED,
					"Location suggestions are unavailable: the local location dataset has not been built and automatic download is disabled.",
					null);
		}
	}

	/**
	 * Starts the background download/index build after startup without delaying the
	 * application.
	 */
	@EventListener(ApplicationReadyEvent.class)
	public void startInBackground() {
		ensureStarted();
	}

	/**
	 * Current status; schedules a (re)build if needed, including a retry once the
	 * failure backoff elapsed.
	 */
	public Status status() {
		ensureStarted();
		return status;
	}

	void ensureStarted() {
		synchronized (lock) {
			State state = status.state();
			if (state == State.READY || state == State.DISABLED || (build != null && !build.isDone())) {
				return;
			}
			if (state == State.FAILED) {
				Instant retryAt = failedAt.plus(retryBackoff);
				if (clock.instant().isBefore(retryAt)) {
					status = new Status(State.FAILED, status.message(), Duration.between(clock.instant(), retryAt));
					return;
				}
			}
			status = loading();
			build = executor.submit(this::buildSafely);
		}
	}

	/**
	 * Waits for the current background build, if any. Intended for tests and
	 * diagnostics.
	 */
	void awaitBuild(Duration timeout) throws Exception {
		Future<?> current;
		synchronized (lock) {
			current = build;
		}
		if (current != null) {
			current.get(timeout.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS);
		}
	}

	public List<Suggestion> suggest(String query, Type type) throws SQLException {
		if (status().state() != State.READY) {
			throw new IllegalStateException(status.message());
		}
		String trimmed = query == null ? "" : query.trim();
		if (trimmed.length() < MIN_QUERY_LENGTH) {
			return List.of();
		}
		int comma = trimmed.indexOf(',');
		String head = normalize(comma < 0 ? trimmed : trimmed.substring(0, comma));
		List<String> qualifiers = comma < 0
				? List.of()
				: Arrays.stream(normalize(trimmed.substring(comma + 1)).split(" ")).filter(s -> !s.isEmpty()).toList();
		if (head.length() < MIN_QUERY_LENGTH) {
			return List.of();
		}
		String sql = "SELECT p.value, p.label, p.search_label, "
				+ "MAX(CASE WHEN k.is_primary = 0 THEN 1 WHEN k.key = ? THEN 100 ELSE 2 END) * p.weight AS score "
				+ "FROM place_keys k JOIN places p ON p.id = k.place_id WHERE k.key >= ? AND k.key < ? AND length(p.value) <= 120 "
				+ (type == Type.DESTINATION ? "AND k.kind = 'city' " : "")
				+ "GROUP BY p.id ORDER BY score DESC, p.label LIMIT ?";
		var config = new SQLiteConfig();
		config.setReadOnly(true);
		var results = new LinkedHashMap<String, Suggestion>();
		try (Connection connection = config.createConnection("jdbc:sqlite:" + database);
				PreparedStatement statement = connection.prepareStatement(sql)) {
			statement.setString(1, head);
			statement.setString(2, head);
			statement.setString(3, head + MAX_CHAR);
			statement.setInt(4, qualifiers.isEmpty() ? MAX_RESULTS * 3 : 500);
			try (var rows = statement.executeQuery()) {
				while (rows.next() && results.size() < MAX_RESULTS) {
					if (matchesQualifiers(rows.getString(3), qualifiers)) {
						results.putIfAbsent(rows.getString(1), new Suggestion(rows.getString(1), rows.getString(2)));
					}
				}
			}
		}
		return List.copyOf(results.values());
	}

	private static boolean matchesQualifiers(String searchLabel, List<String> qualifiers) {
		if (qualifiers.isEmpty()) {
			return true;
		}
		var words = searchLabel.split(" ");
		return qualifiers.stream().allMatch(q -> Arrays.stream(words).anyMatch(w -> w.startsWith(q)));
	}

	static String normalize(String value) {
		if (value == null) {
			return "";
		}
		String text = Normalizer.normalize(value.toLowerCase(Locale.ROOT), Normalizer.Form.NFKD).replaceAll("\\p{M}+",
				"");
		var out = new StringBuilder(text.length());
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			switch (c) {
				case 'ß' -> out.append("ss");
				case 'æ' -> out.append("ae");
				case 'œ' -> out.append("oe");
				case 'ø' -> out.append('o');
				case 'ł' -> out.append('l');
				case 'đ', 'ð' -> out.append('d');
				case 'þ' -> out.append("th");
				case 'ı' -> out.append('i');
				default -> out.append(Character.isLetterOrDigit(c) ? c : ' ');
			}
		}
		return out.toString().trim().replaceAll("\\s+", " ");
	}

	private Status loading() {
		return new Status(State.LOADING,
				"Location suggestions are loading (downloading and indexing city and airport data). Try again shortly.",
				Duration.ofSeconds(5));
	}

	private void buildSafely() {
		try {
			build();
			synchronized (lock) {
				status = new Status(State.READY, "Location suggestions are ready.", null);
			}
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			fail("location index build was interrupted", ex);
		} catch (Exception | LinkageError ex) {
			fail(ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage(), ex);
		}
	}

	private void fail(String reason, Throwable ex) {
		log.error("Building the local location index failed; retrying after {}", retryBackoff, ex);
		synchronized (lock) {
			failedAt = clock.instant();
			status = new Status(State.FAILED, "Location suggestions are unavailable: " + reason
					+ ". Retrying automatically after " + retryBackoff.toMinutes() + " minute(s).", retryBackoff);
		}
	}

	private void build() throws Exception {
		Files.createDirectories(directory);
		try (var channel = FileChannel.open(directory.resolve(".build.lock"), StandardOpenOption.CREATE,
				StandardOpenOption.WRITE); var ignored = channel.lock()) {
			if (isComplete(database)) {
				return;
			}
			log.info("Building local location index in {} (missing datasets are downloaded once). {}", directory,
					ATTRIBUTION);
			for (Dataset dataset : DATASETS) {
				download(dataset);
			}
			Path temporary = directory.resolve("locations.sqlite.building");
			Files.deleteIfExists(temporary);
			try {
				index(temporary);
			} catch (IOException | RuntimeException ex) {
				// The downloaded files are likely corrupt; force a fresh download on the next
				// attempt.
				Files.deleteIfExists(temporary);
				for (Dataset dataset : DATASETS) {
					Files.deleteIfExists(directory.resolve(dataset.fileName()));
				}
				throw ex;
			}
			Files.move(temporary, database, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			Files.writeString(directory.resolve("ATTRIBUTION.txt"), ATTRIBUTION + System.lineSeparator());
			log.info("Local location index is ready");
		}
	}

	private void download(Dataset dataset) throws IOException, InterruptedException {
		Path target = directory.resolve(dataset.fileName());
		if (Files.isRegularFile(target) && Files.size(target) > 0) {
			return;
		}
		Path partial = directory.resolve(dataset.fileName() + ".part");
		Files.deleteIfExists(partial);
		try {
			fetcher.fetch(dataset.uri(), partial);
			if (!Files.isRegularFile(partial) || Files.size(partial) == 0) {
				throw new IOException("Downloaded " + dataset.fileName() + " is empty");
			}
			Files.move(partial, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (IOException ex) {
			Files.deleteIfExists(partial);
			throw new IOException("Could not download " + dataset.fileName() + " from " + dataset.uri().getHost() + " ("
					+ ex.getMessage() + ")", ex);
		} finally {
			Files.deleteIfExists(partial);
		}
	}

	private void index(Path file) throws IOException, SQLException {
		Map<String, String> countries = readCountries(directory.resolve(COUNTRIES.fileName()));
		Map<String, String> admin1 = readAdmin1(directory.resolve(ADMIN1.fileName()));
		try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file)) {
			try (var statement = connection.createStatement()) {
				statement.execute("PRAGMA journal_mode = OFF");
				statement.execute("PRAGMA synchronous = OFF");
				statement.execute(
						"CREATE TABLE places (id INTEGER PRIMARY KEY, kind TEXT NOT NULL, value TEXT NOT NULL, label TEXT NOT NULL, search_label TEXT NOT NULL, weight INTEGER NOT NULL)");
				statement.execute(
						"CREATE TABLE place_keys (key TEXT NOT NULL, kind TEXT NOT NULL, is_primary INTEGER NOT NULL, place_id INTEGER NOT NULL)");
				statement.execute("CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT NOT NULL)");
			}
			connection.setAutoCommit(false);
			try (var places = connection.prepareStatement("INSERT INTO places VALUES (?, ?, ?, ?, ?, ?)");
					var keys = connection.prepareStatement("INSERT INTO place_keys VALUES (?, ?, ?, ?)")) {
				var writer = new PlaceWriter(places, keys);
				int cities = indexCities(writer, countries, admin1);
				int airports = indexAirports(writer, countries);
				if (cities == 0 || airports == 0) {
					throw new IOException("Location datasets contained no usable rows (cities=" + cities + ", airports="
							+ airports + ")");
				}
				writer.flush();
				try (var meta = connection.prepareStatement("INSERT INTO meta VALUES (?, ?)")) {
					for (var entry : Map.of("cities", String.valueOf(cities), "airports", String.valueOf(airports),
							"built_at", clock.instant().toString(), "attribution", ATTRIBUTION).entrySet()) {
						meta.setString(1, entry.getKey());
						meta.setString(2, entry.getValue());
						meta.executeUpdate();
					}
				}
			}
			try (var statement = connection.createStatement()) {
				statement.execute("CREATE INDEX place_keys_lookup ON place_keys (key, kind)");
				statement.execute("INSERT INTO meta VALUES ('schema_version', '" + SCHEMA_VERSION + "')");
			}
			connection.commit();
		}
	}

	private int indexCities(PlaceWriter writer, Map<String, String> countries, Map<String, String> admin1)
			throws IOException, SQLException {
		int count = 0;
		try (var zip = new ZipFile(directory.resolve(CITIES.fileName()).toFile())) {
			var entry = zip.getEntry("cities5000.txt");
			if (entry == null) {
				throw new IOException("cities5000.zip does not contain cities5000.txt");
			}
			try (var reader = new BufferedReader(
					new InputStreamReader(zip.getInputStream(entry), StandardCharsets.UTF_8))) {
				String line;
				while ((line = reader.readLine()) != null) {
					String[] c = line.split("\t", -1);
					if (c.length < 15 || c[1].isBlank()) {
						continue;
					}
					String name = c[1].trim();
					var parts = new ArrayList<String>();
					parts.add(name);
					String region = admin1.get(c[8] + "." + c[10]);
					if (region != null && !region.isBlank() && !normalize(region).equals(normalize(name))) {
						parts.add(region);
					}
					parts.add(countries.getOrDefault(c[8], c[8]));
					String label = String.join(", ", parts);
					// Sections of a city (e.g. Paris arrondissements) rank below real cities.
					long weight = Math.max(1, parseLong(c[14]) / ("PPLX".equals(c[7]) ? 100 : 1));
					writer.add("city", label, label, weight, List.of(name, c[2]), List.of());
					count++;
				}
			}
		}
		return count;
	}

	private int indexAirports(PlaceWriter writer, Map<String, String> countries) throws IOException, SQLException {
		int count = 0;
		try (var csv = new CsvReader(
				Files.newBufferedReader(directory.resolve(AIRPORTS.fileName()), StandardCharsets.UTF_8))) {
			List<String> header = csv.next();
			if (header == null) {
				throw new IOException("airports.csv is empty");
			}
			var column = new HashMap<String, Integer>();
			for (int i = 0; i < header.size(); i++) {
				column.put(header.get(i).replace("\uFEFF", "").trim(), i);
			}
			for (String required : List.of("type", "name", "iso_country", "municipality", "scheduled_service",
					"iata_code")) {
				if (!column.containsKey(required)) {
					throw new IOException("airports.csv is missing column " + required);
				}
			}
			List<String> row;
			while ((row = csv.next()) != null) {
				if (row.size() < header.size()) {
					continue;
				}
				String type = row.get(column.get("type"));
				String iata = row.get(column.get("iata_code")).trim().toUpperCase(Locale.ROOT);
				boolean scheduled = "yes".equalsIgnoreCase(row.get(column.get("scheduled_service")));
				boolean major = "large_airport".equals(type) || "medium_airport".equals(type);
				if (!IATA.matcher(iata).matches() || !AIRPORT_TYPES.contains(type) || !(major || scheduled)) {
					continue;
				}
				String name = row.get(column.get("name")).trim();
				String city = row.get(column.get("municipality")).trim();
				String country = row.get(column.get("iso_country")).trim();
				var parts = new ArrayList<String>();
				parts.add(name + " (" + iata + ")");
				if (!city.isEmpty()) {
					parts.add(city);
				}
				parts.add(countries.getOrDefault(country, country));
				long weight = "large_airport".equals(type) ? 5_000_000 : major ? 500_000 : 50_000;
				var secondary = new ArrayList<String>();
				secondary.add(city);
				String[] words = normalize(name).split(" ");
				for (int i = 1; i < words.length; i++) {
					secondary.add(String.join(" ", Arrays.copyOfRange(words, i, words.length)));
				}
				writer.add("airport", iata, String.join(", ", parts), weight, List.of(iata, name), secondary);
				count++;
			}
		}
		return count;
	}

	private static Map<String, String> readCountries(Path file) throws IOException {
		var countries = new HashMap<String, String>();
		for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
			if (line.startsWith("#") || line.isBlank()) {
				continue;
			}
			String[] c = line.split("\t", -1);
			if (c.length > 4 && !c[0].isBlank() && !c[4].isBlank()) {
				countries.put(c[0].trim(), c[4].trim());
			}
		}
		if (countries.isEmpty()) {
			throw new IOException("countryInfo.txt contained no countries");
		}
		return countries;
	}

	private static Map<String, String> readAdmin1(Path file) throws IOException {
		var regions = new HashMap<String, String>();
		for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
			String[] c = line.split("\t", -1);
			if (c.length > 1 && !c[0].isBlank() && !c[1].isBlank()) {
				regions.put(c[0].trim(), c[1].trim());
			}
		}
		return regions;
	}

	private static long parseLong(String value) {
		try {
			return Long.parseLong(value.trim());
		} catch (NumberFormatException ex) {
			return 0;
		}
	}

	private static boolean isComplete(Path database) {
		if (!Files.isRegularFile(database)) {
			return false;
		}
		var config = new SQLiteConfig();
		config.setReadOnly(true);
		try (Connection connection = config.createConnection("jdbc:sqlite:" + database);
				var statement = connection.createStatement();
				var rows = statement.executeQuery("SELECT value FROM meta WHERE key = 'schema_version'")) {
			return rows.next() && String.valueOf(SCHEMA_VERSION).equals(rows.getString(1));
		} catch (SQLException ex) {
			log.warn("Existing location index {} is unusable and will be rebuilt: {}", database, ex.getMessage());
			return false;
		}
	}

	@Override
	public void destroy() {
		executor.shutdownNow();
	}

	private static final class PlaceWriter {
		private final PreparedStatement places;
		private final PreparedStatement keys;
		private long nextId = 1;
		private int pending;

		PlaceWriter(PreparedStatement places, PreparedStatement keys) {
			this.places = places;
			this.keys = keys;
		}

		void add(String kind, String value, String label, long weight, List<String> primary, List<String> secondary)
				throws SQLException {
			long id = nextId++;
			places.setLong(1, id);
			places.setString(2, kind);
			places.setString(3, value);
			places.setString(4, label);
			places.setString(5, normalize(label));
			places.setLong(6, weight);
			places.addBatch();
			var seen = new LinkedHashSet<String>();
			addKeys(id, kind, primary, 1, seen);
			addKeys(id, kind, secondary, 0, seen);
			if (++pending >= 2000) {
				flush();
			}
		}

		private void addKeys(long id, String kind, List<String> values, int primary, Set<String> seen)
				throws SQLException {
			for (String value : values) {
				String key = normalize(value);
				if (key.isEmpty() || !seen.add(key)) {
					continue;
				}
				keys.setString(1, key);
				keys.setString(2, kind);
				keys.setInt(3, primary);
				keys.setLong(4, id);
				keys.addBatch();
			}
		}

		void flush() throws SQLException {
			places.executeBatch();
			keys.executeBatch();
			pending = 0;
		}
	}
}
