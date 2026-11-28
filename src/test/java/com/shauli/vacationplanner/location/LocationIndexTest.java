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

import com.shauli.vacationplanner.location.LocationFixtures.FakeFetcher;
import com.shauli.vacationplanner.location.LocationFixtures.MutableClock;
import com.shauli.vacationplanner.location.LocationIndex.State;
import com.shauli.vacationplanner.location.LocationIndex.Suggestion;
import com.shauli.vacationplanner.location.LocationIndex.Type;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LocationIndexTest {
	@TempDir
	Path directory;
	private final MutableClock clock = new MutableClock();
	private final List<LocationIndex> indexes = new ArrayList<>();

	@AfterEach
	void shutdown() {
		indexes.forEach(LocationIndex::destroy);
	}

	private LocationIndex index(DatasetFetcher fetcher, boolean autoDownload) {
		var index = new LocationIndex(directory, fetcher, autoDownload, Duration.ofMinutes(5), clock);
		indexes.add(index);
		return index;
	}

	private LocationIndex built(FakeFetcher fetcher) throws Exception {
		var index = index(fetcher, true);
		assertThat(index.status().state()).isIn(State.LOADING, State.READY);
		index.awaitBuild(Duration.ofSeconds(30));
		assertThat(index.status().state()).as(index.status().message()).isEqualTo(State.READY);
		return index;
	}

	private static List<String> values(List<Suggestion> suggestions) {
		return suggestions.stream().map(Suggestion::value).toList();
	}

	@Test
	void downloadsFixedDatasetsOnceAndAnswersCaseAndDiacriticInsensitiveQueries() throws Exception {
		var fetcher = new FakeFetcher();
		var index = built(fetcher);

		assertThat(fetcher.uris).containsExactlyInAnyOrder("https://download.geonames.org/export/dump/countryInfo.txt",
				"https://download.geonames.org/export/dump/admin1CodesASCII.txt",
				"https://download.geonames.org/export/dump/cities5000.zip",
				"https://davidmegginson.github.io/ourairports-data/airports.csv");
		assertThat(index.suggest("sao", Type.DESTINATION))
				.containsExactly(new Suggestion("São Paulo, Brazil", "São Paulo, Brazil"));
		assertThat(index.suggest("  ZÜR ", Type.DESTINATION))
				.containsExactly(new Suggestion("Zürich, Switzerland", "Zürich, Switzerland"));
		assertThat(values(index.suggest("são p", Type.DESTINATION))).containsExactly("São Paulo, Brazil");
		assertThat(values(index.suggest("Port", Type.DESTINATION))).containsExactly("Portland, Oregon, United States",
				"Portland, Maine, United States");
		assertThat(values(index.suggest("portland, ma", Type.DESTINATION)))
				.containsExactly("Portland, Maine, United States");
		assertThat(values(index.suggest("paris", Type.DESTINATION))).containsExactly("Paris, Île-de-France, France",
				"Paris, United States", "Paris 15 Vaugirard, Île-de-France, France");
		assertThat(index.suggest("san", Type.DESTINATION)).hasSize(LocationIndex.MAX_RESULTS);
		Files.list(directory).forEach(file -> assertThat(file.toString()).doesNotEndWith(".part"));
		assertThat(directory.resolve("ATTRIBUTION.txt")).content().contains("GeoNames", "CC BY 4.0", "OurAirports");
		assertThat(fetcher.total()).isEqualTo(4);
	}

	@Test
	void originIncludesAirportCodesAndCitiesWhileDestinationIsCitiesOnly() throws Exception {
		var index = built(new FakeFetcher());

		var jfk = index.suggest("jfk", Type.ORIGIN);
		assertThat(jfk.getFirst()).isEqualTo(
				new Suggestion("JFK", "John F Kennedy International Airport (JFK), New York, United States"));
		assertThat(index.suggest("jfk", Type.DESTINATION)).isEmpty();
		assertThat(values(index.suggest("kennedy", Type.ORIGIN))).containsExactly("JFK");
		assertThat(values(index.suggest("paris", Type.ORIGIN))).containsExactly("Paris, Île-de-France, France", "CDG",
				"Paris, United States", "Paris 15 Vaugirard, Île-de-France, France");
		assertThat(values(index.suggest("port", Type.ORIGIN))).contains("PDX", "Portland, Oregon, United States");
		assertThat(index.suggest("mad", Type.ORIGIN).getFirst().label())
				.isEqualTo("Aeropuerto \"Test\", Madrid (MAD), Madrid, Spain");
		for (String excluded : List.of("hhh", "ccc", "sss", "no code")) {
			assertThat(index.suggest(excluded, Type.ORIGIN)).as(excluded).isEmpty();
		}
	}

	@Test
	void shortAndHostileQueriesAreSafe() throws Exception {
		var index = built(new FakeFetcher());

		assertThat(index.suggest("p", Type.ORIGIN)).isEmpty();
		assertThat(index.suggest("%%", Type.ORIGIN)).isEmpty();
		assertThat(index.suggest("p_", Type.ORIGIN)).isEmpty();
		assertThat(index.suggest("' OR 1=1 --", Type.ORIGIN)).isEmpty();
		assertThat(index.suggest("pa%", Type.DESTINATION)).hasSize(3);
	}

	@Test
	void restartUsesPersistedIndexWithoutAnyDownload() throws Exception {
		built(new FakeFetcher());
		var offline = new FakeFetcher();
		offline.failOn = "countryInfo.txt";

		var restarted = index(offline, true);
		assertThat(restarted.status().state()).isEqualTo(State.READY);
		assertThat(values(restarted.suggest("lon", Type.DESTINATION)))
				.containsExactly("London, England, United Kingdom");
		var noDownload = index(offline, false);
		assertThat(noDownload.status().state()).isEqualTo(State.READY);
		assertThat(offline.total()).isZero();
	}

	@Test
	void downloadFailureIsVisibleCleansUpAndRetriesAfterBackoffReusingCompletedFiles() throws Exception {
		var fetcher = new FakeFetcher();
		fetcher.failOn = "airports.csv";
		var index = index(fetcher, true);
		index.ensureStarted();
		index.awaitBuild(Duration.ofSeconds(30));

		var failed = index.status();
		assertThat(failed.state()).isEqualTo(State.FAILED);
		assertThat(failed.message()).contains("unavailable", "airports.csv", "simulated outage", "Retrying");
		assertThat(failed.retryAfter()).isPositive();
		assertThat(directory.resolve("locations.sqlite")).doesNotExist();
		assertThat(directory.resolve("airports.csv.part")).doesNotExist();
		assertThatThrownBy(() -> index.suggest("paris", Type.DESTINATION)).isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("unavailable");

		clock.advance(Duration.ofMinutes(4));
		assertThat(index.status().state()).isEqualTo(State.FAILED);
		assertThat(fetcher.count("airports.csv")).isEqualTo(1);

		fetcher.failOn = null;
		clock.advance(Duration.ofMinutes(2));
		assertThat(index.status().state()).isIn(State.LOADING, State.READY);
		index.awaitBuild(Duration.ofSeconds(30));
		assertThat(index.status().state()).isEqualTo(State.READY);
		assertThat(fetcher.count("airports.csv")).isEqualTo(2);
		assertThat(fetcher.count("countryInfo.txt")).isEqualTo(1);
		assertThat(fetcher.count("cities5000.zip")).isEqualTo(1);
	}

	@Test
	void corruptDownloadIsDiscardedAndDownloadedAgainOnRetry() throws Exception {
		var corrupt = new FakeFetcher() {
			@Override
			byte[] content(String name) throws IOException {
				return "cities5000.zip".equals(name) && count(name) == 1 ? "not a zip".getBytes() : super.content(name);
			}
		};
		var index = index(corrupt, true);
		index.ensureStarted();
		index.awaitBuild(Duration.ofSeconds(30));
		assertThat(index.status().state()).isEqualTo(State.FAILED);
		assertThat(directory.resolve("cities5000.zip")).doesNotExist();
		assertThat(directory.resolve("locations.sqlite.building")).doesNotExist();

		clock.advance(Duration.ofMinutes(6));
		index.ensureStarted();
		index.awaitBuild(Duration.ofSeconds(30));
		assertThat(index.status().state()).as(index.status().message()).isEqualTo(State.READY);
		assertThat(corrupt.count("cities5000.zip")).isEqualTo(2);
	}

	@Test
	void concurrentRequestsWhileLoadingShareOneBackgroundBuild() throws Exception {
		var release = new CountDownLatch(1);
		var blocking = new FakeFetcher() {
			@Override
			public void fetch(java.net.URI uri, Path target) throws IOException, InterruptedException {
				if (!release.await(10, TimeUnit.SECONDS)) {
					throw new IOException("timed out");
				}
				super.fetch(uri, target);
			}
		};
		var index = index(blocking, true);
		try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
			var futures = new ArrayList<Future<State>>();
			for (int i = 0; i < 16; i++) {
				futures.add(executor.submit(() -> index.status().state()));
			}
			for (var future : futures) {
				assertThat(future.get(5, TimeUnit.SECONDS)).isEqualTo(State.LOADING);
			}
		}
		assertThatThrownBy(() -> index.suggest("paris", Type.ORIGIN)).hasMessageContaining("loading");
		release.countDown();
		index.awaitBuild(Duration.ofSeconds(30));
		assertThat(index.status().state()).isEqualTo(State.READY);
		assertThat(blocking.total()).isEqualTo(4);
	}

	@Test
	void disabledAutoDownloadNeverFetchesAndReportsWhy() {
		var fetcher = new FakeFetcher();
		var index = index(fetcher, false);
		index.startInBackground();

		assertThat(index.status().state()).isEqualTo(State.DISABLED);
		assertThat(index.status().message()).contains("automatic download is disabled");
		assertThat(fetcher.total()).isZero();
		assertThat(directory.resolve("locations.sqlite")).doesNotExist();
	}

	@Test
	void normalizesCaseDiacriticsAndPunctuation() {
		assertThat(LocationIndex.normalize("  São-Paulo,  ZÜRICH ")).isEqualTo("sao paulo zurich");
		assertThat(LocationIndex.normalize("Łódź Straße Øslo")).isEqualTo("lodz strasse oslo");
	}
}
