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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Small, realistic excerpts of the GeoNames and OurAirports files, served by an
 * in-memory fake downloader.
 */
public final class LocationFixtures {
	static final String COUNTRIES = """
			#ISO	ISO3	ISO-Numeric	fips	Country	Capital
			US	USA	840	US	United States	Washington
			FR	FRA	250	FR	France	Paris
			BR	BRA	076	BR	Brazil	Brasilia
			CH	CHE	756	SZ	Switzerland	Bern
			GB	GBR	826	UK	United Kingdom	London
			ES	ESP	724	SP	Spain	Madrid
			""";
	static final String ADMIN1 = """
			US.OR	Oregon	Oregon	5744337
			US.ME	Maine	Maine	4971068
			FR.11	Île-de-France	Ile-de-France	3012874
			BR.27	São Paulo	Sao Paulo	3448433
			CH.ZH	Zurich	Zurich	2657895
			GB.ENG	England	England	6269131
			""";
	static final String AIRPORTS = """
			"id","ident","type","name","latitude_deg","longitude_deg","elevation_ft","continent","iso_country","iso_region","municipality","scheduled_service","icao_code","iata_code","gps_code","local_code","home_link","wikipedia_link","keywords"
			3622,"KJFK","large_airport","John F Kennedy International Airport",40.63,-73.77,13,"NA","US","US-NY","New York","yes","KJFK","JFK","KJFK","JFK",,,"Manhattan, New York City, NYC, Idlewild"
			4243,"LEMD","large_airport","Aeropuerto ""Test"", Madrid",40.47,-3.56,1998,"EU","ES","ES-M","Madrid","yes","LEMD","MAD","LEMD",,,,"multi
			line keywords"
			3709,"KPDX","large_airport","Portland International Airport",45.58,-122.59,31,"NA","US","US-OR","Portland","yes","KPDX","PDX","KPDX","PDX",,,
			4185,"LFPG","large_airport","Charles de Gaulle International Airport",49.01,2.55,392,"EU","FR","FR-IDF","Paris","yes","LFPG","CDG","LFPG",,,,
			1,"HHH1","heliport","Some Heliport",0,0,0,"NA","US","US-NY","New York","yes",,"HHH",,,,,
			2,"CCC1","closed","Closed Airport",0,0,0,"NA","US","US-NY","New York","no",,"CCC",,,,,
			3,"SSS1","small_airport","Private Strip",0,0,0,"NA","US","US-NY","New York","no",,"SSS",,,,,
			4,"NOIA","medium_airport","No Code Airport",0,0,0,"NA","US","US-NY","New York","yes",,,,,,,
			""";

	private LocationFixtures() {
	}

	static String cities() {
		var rows = new ArrayList<String>();
		rows.add(city(2988507, "Paris", "Paris", "FR", "11", 2138551));
		rows.add(city(4717560, "Paris", "Paris", "US", "TX", 24171));
		rows.add(city(6545270, "Paris 15 Vaugirard", "Paris 15 Vaugirard", "FR", "11", 235178).replace("PPL", "PPLX"));
		rows.add(city(5746545, "Portland", "Portland", "US", "OR", 652503));
		rows.add(city(4975802, "Portland", "Portland", "US", "ME", 66881));
		rows.add(city(3448439, "São Paulo", "Sao Paulo", "BR", "27", 10021295));
		rows.add(city(2657896, "Zürich", "Zurich", "CH", "ZH", 341730));
		rows.add(city(2643743, "London", "London", "GB", "ENG", 8961989));
		for (int i = 1; i <= 12; i++) {
			rows.add(city(9000000 + i, "Santa Town " + i, "Santa Town " + i, "US", "OR", 10000 + i));
		}
		return String.join("\n", rows) + "\n";
	}

	private static String city(int id, String name, String ascii, String country, String admin1, long population) {
		return String.join("\t", String.valueOf(id), name, ascii, "", "0", "0", "P", "PPL", country, "", admin1, "", "",
				"", String.valueOf(population), "", "0", "Etc/UTC", "2024-01-01");
	}

	static byte[] citiesZip(String content) throws IOException {
		var bytes = new java.io.ByteArrayOutputStream();
		try (var zip = new ZipOutputStream(bytes)) {
			zip.putNextEntry(new ZipEntry("cities5000.txt"));
			zip.write(content.getBytes(StandardCharsets.UTF_8));
			zip.closeEntry();
		}
		return bytes.toByteArray();
	}

	/**
	 * Fake downloader serving the fixtures by file name, recording requested URLs.
	 */
	static class FakeFetcher implements DatasetFetcher {
		final Map<String, AtomicInteger> calls = new ConcurrentHashMap<>();
		final List<String> uris = java.util.Collections.synchronizedList(new ArrayList<>());
		volatile String failOn;

		@Override
		public void fetch(java.net.URI uri, Path target) throws IOException, InterruptedException {
			uris.add(uri.toString());
			String name = uri.getPath().substring(uri.getPath().lastIndexOf('/') + 1);
			calls.computeIfAbsent(name, k -> new AtomicInteger()).incrementAndGet();
			if (name.equals(failOn)) {
				Files.writeString(target, "partial");
				throw new IOException("simulated outage");
			}
			Files.write(target, content(name));
		}

		byte[] content(String name) throws IOException {
			return switch (name) {
				case "countryInfo.txt" -> COUNTRIES.getBytes(StandardCharsets.UTF_8);
				case "admin1CodesASCII.txt" -> ADMIN1.getBytes(StandardCharsets.UTF_8);
				case "cities5000.zip" -> citiesZip(cities());
				case "airports.csv" -> AIRPORTS.getBytes(StandardCharsets.UTF_8);
				default -> throw new IOException("unexpected " + name);
			};
		}

		int count(String name) {
			return calls.getOrDefault(name, new AtomicInteger()).get();
		}

		int total() {
			return calls.values().stream().mapToInt(AtomicInteger::get).sum();
		}
	}

	static final class MutableClock extends Clock {
		final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-01-01T00:00:00Z"));

		void advance(Duration duration) {
			now.updateAndGet(instant -> instant.plus(duration));
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return this;
		}

		@Override
		public Instant instant() {
			return now.get();
		}
	}

	/**
	 * Builds a complete fixture index in {@code directory} without network access.
	 */
	public static void buildIndex(Path directory) throws Exception {
		var index = new LocationIndex(directory, new FakeFetcher(), Duration.ofMinutes(5), Clock.systemUTC());
		try {
			index.ensureStarted();
			index.awaitBuild(Duration.ofSeconds(30));
			if (index.status().state() != LocationIndex.State.READY) {
				throw new IllegalStateException(index.status().message());
			}
		} finally {
			index.destroy();
		}
	}

	public static LocationIndex readyIndex(Path directory) throws Exception {
		buildIndex(directory);
		return new LocationIndex(directory, new FakeFetcher(), Duration.ofMinutes(5), Clock.systemUTC());
	}
}