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
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

final class HttpDatasetFetcher implements DatasetFetcher {
	static final long MAX_BYTES = 200L * 1024 * 1024;
	private final HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL)
			.connectTimeout(Duration.ofSeconds(20)).build();

	@Override
	public void fetch(URI uri, Path target) throws IOException, InterruptedException {
		if (!"https".equalsIgnoreCase(uri.getScheme())) {
			throw new IOException("Refusing non-HTTPS dataset URL " + uri);
		}
		var request = HttpRequest.newBuilder(uri).timeout(Duration.ofMinutes(5))
				.header("User-Agent", "vacation-planner-agent location index").GET().build();
		HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
		try (InputStream body = response.body()) {
			if (response.statusCode() != 200) {
				throw new IOException("HTTP " + response.statusCode() + " downloading " + uri);
			}
			try (OutputStream out = Files.newOutputStream(target)) {
				byte[] buffer = new byte[64 * 1024];
				long total = 0;
				int read;
				while ((read = body.read(buffer)) != -1) {
					total += read;
					if (total > MAX_BYTES) {
						throw new IOException("Dataset " + uri + " exceeds " + MAX_BYTES + " bytes");
					}
					out.write(buffer, 0, read);
				}
			}
		}
	}
}
