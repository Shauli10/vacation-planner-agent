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

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.StringReader;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CsvReaderTest {
	@Test
	void parsesQuotedCommasEscapedQuotesEmbeddedNewlinesEmptyFieldsAndCrLf() throws IOException {
		var csv = new CsvReader(new StringReader("a,\"b, c\",\"say \"\"hi\"\"\"\r\n,\"multi\nline\",\n\"last\""));
		assertThat(csv.next()).containsExactly("a", "b, c", "say \"hi\"");
		assertThat(csv.next()).containsExactly("", "multi\nline", "");
		assertThat(csv.next()).isEqualTo(List.of("last"));
		assertThat(csv.next()).isNull();
	}

	@Test
	void rejectsUnterminatedQuotes() {
		var csv = new CsvReader(new StringReader("a,\"broken\n"));
		assertThatThrownBy(csv::next).isInstanceOf(IOException.class).hasMessageContaining("unterminated");
	}
}