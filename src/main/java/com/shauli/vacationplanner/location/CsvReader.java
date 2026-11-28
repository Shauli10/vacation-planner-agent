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

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.List;

/**
 * Minimal RFC 4180 reader: quoted fields, escaped quotes, embedded commas and
 * line breaks, LF or CRLF endings.
 */
final class CsvReader implements Closeable {
	private final BufferedReader in;

	CsvReader(Reader reader) {
		this.in = reader instanceof BufferedReader buffered ? buffered : new BufferedReader(reader);
	}

	List<String> next() throws IOException {
		var fields = new ArrayList<String>();
		var field = new StringBuilder();
		boolean quoted = false;
		boolean fieldWasQuoted = false;
		boolean any = false;
		int c;
		while ((c = in.read()) != -1) {
			any = true;
			if (quoted) {
				if (c == '"') {
					in.mark(1);
					int next = in.read();
					if (next == '"') {
						field.append('"');
					} else {
						quoted = false;
						if (next != -1) {
							in.reset();
						}
					}
				} else {
					field.append((char) c);
				}
			} else if (c == '"' && field.isEmpty() && !fieldWasQuoted) {
				quoted = true;
				fieldWasQuoted = true;
			} else if (c == ',') {
				fields.add(field.toString());
				field.setLength(0);
				fieldWasQuoted = false;
			} else if (c == '\n' || c == '\r') {
				if (c == '\r') {
					in.mark(1);
					int next = in.read();
					if (next != '\n' && next != -1) {
						in.reset();
					}
				}
				fields.add(field.toString());
				return fields;
			} else {
				field.append((char) c);
			}
		}
		if (quoted) {
			throw new IOException("Malformed CSV: unterminated quoted field");
		}
		if (!any) {
			return null;
		}
		fields.add(field.toString());
		return fields;
	}

	@Override
	public void close() throws IOException {
		in.close();
	}
}
