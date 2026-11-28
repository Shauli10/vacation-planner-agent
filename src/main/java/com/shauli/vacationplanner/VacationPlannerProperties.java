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
package com.shauli.vacationplanner;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "embabel.vacation")
public class VacationPlannerProperties {

	private String defaultCurrency = "USD";
	private int maxFlightOptions = 3;
	private int maxHotelOptions = 100;
	private double staySearchRadiusKm = 30;
	private double attractionSearchRadiusKm = 30;
	private int maxAttractionsPerDay = 3;
	private int budgetBufferPercent = 10;
	private Providers providers = new Providers();

	public String getDefaultCurrency() {
		return defaultCurrency;
	}

	public void setDefaultCurrency(String defaultCurrency) {
		this.defaultCurrency = defaultCurrency;
	}

	public int getMaxFlightOptions() {
		return maxFlightOptions;
	}

	public void setMaxFlightOptions(int maxFlightOptions) {
		this.maxFlightOptions = maxFlightOptions;
	}

	public int getMaxHotelOptions() {
		return maxHotelOptions;
	}

	public void setMaxHotelOptions(int maxHotelOptions) {
		this.maxHotelOptions = maxHotelOptions;
	}

	public double getStaySearchRadiusKm() {
		return staySearchRadiusKm;
	}

	public void setStaySearchRadiusKm(double staySearchRadiusKm) {
		if (!Double.isFinite(staySearchRadiusKm) || staySearchRadiusKm <= 0) {
			throw new IllegalArgumentException("stay-search-radius-km must be a positive finite number");
		}

		this.staySearchRadiusKm = staySearchRadiusKm;
	}

	public double getAttractionSearchRadiusKm() {
		return attractionSearchRadiusKm;
	}

	public void setAttractionSearchRadiusKm(double attractionSearchRadiusKm) {
		if (!Double.isFinite(attractionSearchRadiusKm) || attractionSearchRadiusKm <= 0) {
			throw new IllegalArgumentException("attraction-search-radius-km must be a positive finite number");
		}
		this.attractionSearchRadiusKm = attractionSearchRadiusKm;
	}

	public int getMaxAttractionsPerDay() {
		return maxAttractionsPerDay;
	}

	public void setMaxAttractionsPerDay(int maxAttractionsPerDay) {
		this.maxAttractionsPerDay = maxAttractionsPerDay;
	}

	public int getBudgetBufferPercent() {
		return budgetBufferPercent;
	}

	public void setBudgetBufferPercent(int budgetBufferPercent) {
		this.budgetBufferPercent = budgetBufferPercent;
	}

	public Providers getProviders() {
		return providers;
	}

	public void setProviders(Providers providers) {
		this.providers = providers;
	}

	public static class Providers {
		private String mode = "stub";

		public String getMode() {
			return mode;
		}

		public void setMode(String mode) {
			this.mode = mode;
		}
	}
}
