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

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LookupCacheTest {
	@TempDir
	Path directory;
	private final ObjectMapper mapper = new ObjectMapper();
	private final Clock start = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);

	@Test
	void persistsSeparatesKeysAndExpiresAfterTwentyFourHours() {
		var path = directory.resolve("cache.sqlite");
		var cache = new LookupCache(path, start);
		var calls = new AtomicInteger();
		var value = mapper.createObjectNode().put("id", "BCN");
		assertThat(cache.get("airport", " Barcelona ", () -> {
			calls.incrementAndGet();
			return value;
		}, v -> true)).isEqualTo(value);
		var restarted = new LookupCache(path, start);
		restarted.get("airport", "barcelona", () -> {
			calls.incrementAndGet();
			return value;
		}, v -> true);
		restarted.get("locations", "barcelona", () -> {
			calls.incrementAndGet();
			return value;
		}, v -> true);
		restarted.get("airport", "Barcelona, Spain", () -> {
			calls.incrementAndGet();
			return value;
		}, v -> true);
		assertThat(calls).hasValue(3);
		new LookupCache(path, Clock.offset(start, Duration.ofHours(24))).get("airport", "Barcelona", () -> {
			calls.incrementAndGet();
			return value;
		}, v -> true);
		assertThat(calls).hasValue(4);
	}

	@Test
	void doesNotCacheFailuresOrInvalidValues() {
		var cache = new LookupCache(directory.resolve("cache.sqlite"), start);
		assertThatThrownBy(() -> cache.get("airport", "x", () -> {
			throw new TravelSearchException("failed");
		}, v -> true)).isInstanceOf(TravelSearchException.class);
		var calls = new AtomicInteger();
		for (int i = 0; i < 2; i++) {
			cache.get("airport", "x", () -> {
				calls.incrementAndGet();
				return mapper.createObjectNode();
			}, v -> v.has("id"));
		}
		assertThat(calls).hasValue(2);
	}

	@Test
	void concurrentRequestsShareSingleLookup() throws Exception {
		var cache = new LookupCache(directory.resolve("cache.sqlite"), start);
		var calls = new AtomicInteger();
		var entered = new CountDownLatch(1);
		var release = new CountDownLatch(1);
		try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
			var tasks = new ArrayList<java.util.concurrent.Future<?>>();
			for (int i = 0; i < 8; i++) {
				tasks.add(executor.submit(() -> cache.get("airport", "BCN", () -> {
					calls.incrementAndGet();
					entered.countDown();
					try {
						if (!release.await(5, TimeUnit.SECONDS)) {
							throw new IllegalStateException("timed out");
						}
					} catch (InterruptedException ex) {
						Thread.currentThread().interrupt();
						throw new IllegalStateException(ex);
					}
					return mapper.createObjectNode().put("id", "BCN");
				}, v -> true)));
			}
			assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
			release.countDown();
			for (var task : tasks) {
				task.get(5, TimeUnit.SECONDS);
			}
		}
		assertThat(calls).hasValue(1);
	}
}
