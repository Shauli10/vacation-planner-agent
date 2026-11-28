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
package com.shauli.vacationplanner.provider.search;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.util.Locale;
import java.util.function.Predicate;
import java.util.function.Supplier;

@Component
public class LookupCache {
	private static final Logger log = LoggerFactory.getLogger(LookupCache.class);
	private static final int MAX_ENTRIES = 10000;
	private final String url;
	private final Clock clock;
	private final ObjectMapper mapper = new ObjectMapper();
	private final Object[] locks = new Object[64];

	@Autowired
	public LookupCache(@Value("${embabel.vacation.lookup-cache.path:.vacation-cache/lookups.sqlite}") String path) {
		this(Path.of(path), Clock.systemUTC());
	}

	LookupCache(Path path, Clock clock) {
		this.clock = clock;
		this.url = "jdbc:sqlite:" + path.toAbsolutePath();
		for (int i = 0; i < locks.length; i++) {
			locks[i] = new Object();
		}
		try {
			Path parent = path.toAbsolutePath().getParent();
			Files.createDirectories(parent);
			try (var connection = DriverManager.getConnection(url); var statement = connection.createStatement()) {
				statement.execute(
						"CREATE TABLE IF NOT EXISTS lookups (cache_key TEXT PRIMARY KEY, value TEXT NOT NULL, expires_at INTEGER NOT NULL)");
			}
		} catch (IOException | SQLException ex) {
			log.warn("Cannot initialize lookup cache; lookups will use the provider: {}", ex.getMessage());
		}
	}

	JsonNode get(String kind, String query, Supplier<JsonNode> loader, Predicate<JsonNode> valid) {
		String key = kind + ":" + query.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
		synchronized (locks[Math.floorMod(key.hashCode(), locks.length)]) {
			JsonNode cached = read(key);
			if (cached != null && valid.test(cached)) {
				return cached;
			}
			JsonNode value = loader.get();
			if (valid.test(value)) {
				write(key, value);
			}
			return value;
		}
	}

	private JsonNode read(String key) {
		try (var connection = DriverManager.getConnection(url);
				var statement = connection
						.prepareStatement("SELECT value FROM lookups WHERE cache_key = ? AND expires_at > ?")) {
			statement.setString(1, key);
			statement.setLong(2, clock.millis());
			try (var rows = statement.executeQuery()) {
				return rows.next() ? mapper.readTree(rows.getString(1)) : null;
			}
		} catch (SQLException | JsonProcessingException ex) {
			log.warn("Cannot read lookup cache; using provider: {}", ex.getMessage());
			return null;
		}
	}

	private void write(String key, JsonNode value) {
		try (var connection = DriverManager.getConnection(url)) {
			connection.setAutoCommit(false);
			try (var cleanup = connection.prepareStatement("DELETE FROM lookups WHERE expires_at <= ?");
					var insert = connection.prepareStatement("INSERT OR REPLACE INTO lookups VALUES (?, ?, ?)");
					var trim = connection.prepareStatement(
							"DELETE FROM lookups WHERE cache_key IN (SELECT cache_key FROM lookups ORDER BY expires_at DESC LIMIT -1 OFFSET ?)")) {
				cleanup.setLong(1, clock.millis());
				cleanup.executeUpdate();
				insert.setString(1, key);
				insert.setString(2, value.toString());
				insert.setLong(3, clock.millis() + Duration.ofHours(24).toMillis());
				insert.executeUpdate();
				trim.setInt(1, MAX_ENTRIES);
				trim.executeUpdate();
				connection.commit();
			}
		} catch (SQLException ex) {
			log.warn("Cannot write lookup cache; continuing without persistence: {}", ex.getMessage());
		}
	}
}
