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
package com.shauli.vacationplanner.support;

public final class ReviewQuality {
	public static final double MIN_RATING = 4.0;
	public static final int MIN_REVIEWS = 100;

	private ReviewQuality() {
	}

	public static boolean meetsThreshold(Double rating, Integer reviews) {
		return rating != null && Double.isFinite(rating) && rating >= MIN_RATING && rating <= 5 && reviews != null
				&& reviews >= MIN_REVIEWS;
	}

	public static String exclusionWarning(String category, int count) {
		return "Excluded " + count + " " + category
				+ " results with fewer than 100 reviews, a rating below 4.0/5, or missing or invalid review data.";
	}
}
