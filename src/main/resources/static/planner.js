"use strict";
(() => {
  const form = document.getElementById("trip-form");
  const ages = document.getElementById("child-ages");
  const errors = document.getElementById("form-errors");
  const result = document.getElementById("result-content");
  const submit = document.getElementById("submit");
  const field = name => form.elements.namedItem(name);
  const today = new Date();
  const localToday = `${today.getFullYear()}-${String(today.getMonth()+1).padStart(2,"0")}-${String(today.getDate()).padStart(2,"0")}`;
  field("startDate").min = localToday;
  field("endDate").min = localToday;

  function showErrors(messages) {
    errors.replaceChildren();
    errors.hidden = !messages.length;
    if (!messages.length) return;
    const heading = document.createElement("strong");
    heading.textContent = "Please check your trip details:";
    const list = document.createElement("ul");
    messages.forEach(message => { const li = document.createElement("li"); li.textContent = message; list.append(li); });
    errors.append(heading, list);
  }
  function updateAges() {
    const old = [...ages.querySelectorAll("input")].map(input => input.value);
    ages.replaceChildren();
    const count = Number(field("children").value);
    if (!Number.isInteger(count) || count < 0 || count > 8) return;
    const container = document.createElement("div");
    container.className = "age-fields";
    for (let i = 0; i < count; i++) {
      const label = document.createElement("label");
      label.textContent = `Child ${i+1} age *`;
      const input = document.createElement("input");
      input.type = "number"; input.min = "0"; input.max = "17"; input.step = "1"; input.required = true;
      input.value = old[i] ?? ""; input.setAttribute("aria-label", `Child ${i+1} age`);
      label.append(input); container.append(label);
    }
    ages.append(container);
  }
  field("children").addEventListener("input", updateAges);
  const flexFields = ["departureDaysBefore", "departureDaysAfter", "returnDaysBefore", "returnDaysAfter"];
  const loyaltyMemberships = [["loyaltyHyatt", "hyatt"], ["loyaltyMarriott", "marriott"], ["loyaltyHilton", "hilton"]];
  const loyaltyPoints = [["pointsAmex", "amex"], ["pointsChase", "chase"]];
  function updateFlexibility() {
    const enabled = field("searchFlights").checked;
    document.getElementById("flight-flexibility").hidden = !enabled;
    ["flexDeparture", "flexReturn"].forEach(name => { field(name).disabled = !enabled; });
    flexFields.forEach((name, i) => { field(name).disabled = !enabled || !field(i < 2 ? "flexDeparture" : "flexReturn").checked; });
    const count = flexFields.map(name => field(name).disabled ? 0 : Number(field(name).value));
    const valid = flexFields.every(name => field(name).disabled || field(name).checkValidity());
    document.getElementById("flight-search-count").textContent = valid
      ? `Up to ${(1 + count[0] + count[1]) * (1 + count[2] + count[3])} flight searches; invalid date pairs are skipped.`
      : "Enter 0 to 2 days in each direction.";
  }
  ["flexDeparture", "flexReturn", ...flexFields].forEach(name => field(name).addEventListener("input", updateFlexibility));
  function updateSearchTypes() {
    const flights = field("searchFlights").checked;
    const needsAges = flights || field("searchStay").checked;
    field("origin").required = flights;
    document.getElementById("origin-label").hidden = !flights;
    document.getElementById("direct-label").hidden = !flights;
    document.getElementById("flight-airports-hint").hidden = !flights;
    const stays = field("searchStay").checked;
    document.getElementById("stay-loyalty").hidden = !stays;
    [...loyaltyMemberships, ...loyaltyPoints].forEach(([name]) => { field(name).disabled = !stays; });
    document.getElementById("start-date-label").textContent = flights ? "Departure *" : "Start / check-in *";
    document.getElementById("end-date-label").textContent = flights ? "Return *" : "End / checkout *";
    ages.hidden = !needsAges;
    updateFlexibility();
  }
  ["searchFlights", "searchStay", "searchAttractions"].forEach(name => field(name).addEventListener("change", () => {
    if (field(name).checked) {
      if (name === "searchFlights") {
        field("searchStay").checked = false;
        field("searchAttractions").checked = false;
      } else {
        field("searchFlights").checked = false;
      }
    }
    updateSearchTypes();
  }));
  updateSearchTypes();

  function validate() {
    const messages = [];
    if (!["searchFlights", "searchStay", "searchAttractions"].some(name => field(name).checked)) messages.push("Select at least one of flights, stay or attractions.");
    if (field("searchFlights").checked && !field("origin").value.trim()) messages.push("Enter a departure city or airport.");
    if (!field("startDate").value || field("startDate").value < localToday) messages.push("Choose today or a future start date.");
    if (!field("endDate").value || field("endDate").value <= field("startDate").value) messages.push("Choose an end date after the start date.");
    else if (field("startDate").value && (Date.parse(field("endDate").value) - Date.parse(field("startDate").value)) / 86400000 > 365) messages.push("Trips cannot exceed 365 days.");
    const adults = field("adults"), children = field("children");
    if (!adults.checkValidity()) messages.push("Enter between 1 and 9 adults.");
    if (!children.checkValidity()) messages.push("Enter between 0 and 8 children.");
    if (adults.checkValidity() && children.checkValidity() && Number(adults.value) + Number(children.value) > 9) messages.push("A maximum of 9 travelers can be searched.");
    const ageInputs = [...ages.querySelectorAll("input")];
    if ((field("searchFlights").checked || field("searchStay").checked) && ageInputs.some(input => !input.checkValidity())) messages.push("Enter an age from 0 to 17 for every child.");
    else if (field("searchFlights").checked && ageInputs.some(input => Number(input.value) < 2)) messages.push("Flight searches for children under 2 are not supported yet.");
    if (field("budgetMax").value && !field("budgetMax").checkValidity()) messages.push("Enter a valid budget greater than zero.");
    if (!field("currency").checkValidity()) messages.push("Enter a three-letter currency code.");
    if (flexFields.some(name => !field(name).disabled && !field(name).checkValidity())) messages.push("Flight flexibility must be between 0 and 2 days in each direction.");
    if (loyaltyPoints.some(([name]) => !field(name).disabled && field(name).value && !field(name).checkValidity())) messages.push("Point balances must be whole numbers between 0 and 1,000,000,000.");
    return messages;
  }
  function element(tag, text, className) {
    const el = document.createElement(tag); if (text != null) el.textContent = text; if (className) el.className = className; return el;
  }
  function link(parent, url, label) {
    try {
      const parsed = new URL(url);
      if (!["http:", "https:"].includes(parsed.protocol)) return;
      const a = element("a", label); a.href = parsed.href; a.target = "_blank"; a.rel = "noopener noreferrer"; parent.append(a);
    } catch { /* Invalid provider links are not displayed. */ }
  }
  function card(title, cls) {
    const box = element("section", null, `result-card${cls ? " " + cls : ""}`);
    box.append(element("h3", title)); result.append(box); return box;
  }
  function money(value, currency) {
    if (value == null || !Number.isFinite(value)) return "Unknown";
    try { return new Intl.NumberFormat(undefined, {style:"currency", currency}).format(value); }
    catch { return `${value} ${currency || ""}`; }
  }
  function hasPropertySource(hotel) {
    try {
      const url = new URL(hotel.sourceUrl);
      return ["http:", "https:"].includes(url.protocol) && !!url.hostname && !url.username && !url.password;
    } catch { return false; }
  }
  function render(plan, selection) {
    result.className = ""; result.replaceChildren();
    if (plan.status === "VALIDATION_FAILED") {
      const box = card("More details needed", "warning");
      (plan.validationErrors || []).forEach(error => box.append(element("p", error.message))); return;
    }
    if (plan.warnings?.length) {
      const box = card("Things to know", "warning"), list = element("ul");
      plan.warnings.forEach(warning => list.append(element("li", warning))); box.append(list);
    }
    const destination = card("Destination");
    if (plan.selectedDestination) {
      const d = plan.selectedDestination;
      destination.append(element("h4", [d.name, d.country].filter(Boolean).join(" · ")), element("p", d.reason));
      (d.sourceUrls || []).forEach(url => { link(destination, url, "Research source"); destination.append(" "); });
    } else destination.append(element("p", "No destination found."));
    (plan.destinationOptions || []).filter(d => d.name !== plan.selectedDestination?.name).forEach(d => {
      const item = element("div", null, "item");
      item.append(element("h4", [d.name, d.country].filter(Boolean).join(" · ")), element("p", d.reason));
      (d.sourceUrls || []).forEach(url => { link(item, url, "Research source"); item.append(" "); });
      destination.append(item);
    });
    if (selection.searchFlights) {
    const flights = card("Flights");
    if (!plan.flights?.length) flights.append(element("p", "No flight options available."));
    (plan.flights || []).forEach(f => {
      const item = element("div", null, "item");
      item.append(element("h4", f.carrier), element("p", `${f.departure} → ${f.arrival} · ${f.stops} stops`),
        element("p", `${money(f.price, f.currency)} · ${f.priceBasis || "Price basis unverified"}`));
      if (f.outboundDate && f.returnDate) item.append(element("p", `Flight dates: ${f.outboundDate} to ${f.returnDate} (return flight not selected)`));
      if (f.bookingUrl) link(item, f.bookingUrl, "View offer"); flights.append(item);
    });
    }
    if (selection.searchStay) {
    const hotels = card("Stays");
    const stays = (plan.hotels || []).filter(hasPropertySource);
    if (!stays.length) hotels.append(element("p", "No accommodation options with a property source available."));
    const renderStay = h => {
      const item = element("div", null, "item");
      const distance = h.distanceFromDestinationKm != null ? `${h.distanceFromDestinationKm.toFixed(1)} km from destination center` : null;
      item.append(element("h4", h.name), element("p", [h.propertyType, h.locationSummary, distance, h.rating > 0 ? `${h.rating} rating${h.reviews != null ? ` (${h.reviews} reviews)` : ""}` : "Rating unknown"].filter(Boolean).join(" · ")),
        element("p", h.totalStayPrice != null ? `${money(h.totalStayPrice, h.currency)} total stay` : h.nightlyRate > 0 ? `${money(h.nightlyRate, h.currency)} / night` : "Price unknown"));
      if (h.bookingUrl) link(item, h.bookingUrl, "View offer");
      if (h.sourceUrl) { item.append(" "); link(item, h.sourceUrl, "Property source"); }
      (h.loyaltyHints || []).forEach(hint => item.append(element("p", hint)));
      hotels.append(item);
    };
    const nearby = stays.filter(h => h.distanceFromDestinationKm != null);
    const unlocated = stays.filter(h => h.locationUnverified && h.distanceFromDestinationKm == null);
    const other = stays.filter(h => !h.locationUnverified && h.distanceFromDestinationKm == null);
    if (nearby.length) {
      hotels.append(element("h4", "Within search radius (location unverified)"));
      nearby.forEach(renderStay);
    }
    if (unlocated.length) {
      hotels.append(element("h4", "Distance unknown (location unverified)"));
      unlocated.forEach(renderStay);
    }
    other.forEach(renderStay);
    }
    if (selection.searchAttractions) {
    if (plan.dailyPlans?.length) {
      const itinerary = card("Suggested daily itinerary");
      itinerary.append(element("p", "Illustrative suggestions only; check routes, opening hours, meal service and reservations."));
      plan.dailyPlans.forEach(day => {
        const item = element("div", null, "item");
        item.append(element("h4", day.date));
        if (day.activities?.length) {
          item.append(element("p", "Attractions"));
          const activities = element("ul");
          day.activities.forEach(activity => {
            const entry = element("li");
            entry.append(element("span", activity.name));
            if (activity.sourceUrl) { entry.append(" · "); link(entry, activity.sourceUrl, "Source"); }
            activities.append(entry);
          });
          item.append(activities);
        } else item.append(element("p", "No attraction assigned."));
        [["Lunch", day.lunch], ["Dinner", day.dinner]].forEach(([meal, restaurant]) => {
          const entry = element("p");
          if (!restaurant) entry.textContent = `${meal}: Not assigned`;
          else {
            const details = [restaurant.name, restaurant.category, restaurant.address,
              restaurant.rating != null ? `${restaurant.rating} rating${restaurant.reviews != null ? ` (${restaurant.reviews} reviews)` : ""}` : null].filter(Boolean).join(" · ");
            entry.append(element("span", `${meal}: ${details} `));
            link(entry, restaurant.sourceUrl, "Restaurant source");
          }
          item.append(entry);
        });
        itinerary.append(item);
      });
    }
    const attractions = card("Recommended attractions");
    window.renderAttractionList(attractions, plan.attractions || []);
    }
    if (plan.budget) {
      const box = card("Estimated budget"), b = plan.budget;
      box.append(element("div", money(b.total, b.currency), "budget-total"),
        element("p", "Illustrative estimate, not a quote. Some costs may be excluded."));
      if (plan.hotels?.some(h => !h.locationUnverified && !hasPropertySource(h))) {
        box.append(element("p", "The lodging estimate may include stays hidden because they have no property source."));
      }
      ["flights","lodging","activities","food","transport","buffer"].forEach(key => {
        const unverifiedStaysOnly = key === "lodging" && plan.hotels?.length && plan.hotels.every(h => h.locationUnverified);
        const value = key === "activities" ? "Not included (attractions not selected)"
          : unverifiedStaysOnly ? "Not included (locations unverified)" : money(b[key], b.currency);
        box.append(element("p", `${key[0].toUpperCase()+key.slice(1)}: ${value}`));
      });
    }
    if (plan.assumptions?.length) { const box = card("Assumptions"); plan.assumptions.forEach(text => box.append(element("p", text))); }
  }
  form.addEventListener("submit", async event => {
    event.preventDefault(); const messages = validate(); showErrors(messages); if (messages.length) return;
    const data = Object.fromEntries(new FormData(form));
    data.origin = data.origin.trim(); data.destination = data.destination.trim();
    data.adults = Number(data.adults); data.children = Number(data.children);
    data.budgetMax = data.budgetMax ? Number(data.budgetMax) : null;
    data.searchFlights = field("searchFlights").checked;
    data.searchStay = field("searchStay").checked;
    data.searchAttractions = field("searchAttractions").checked;
    data.loyalty = data.searchStay ? {
      memberships: loyaltyMemberships.filter(([name]) => field(name).checked).map(([, program]) => program),
      pointsBalances: loyaltyPoints.filter(([name]) => field(name).value !== "").map(([name, program]) => ({program, points: Number(field(name).value)}))
    } : null;
    [...loyaltyMemberships, ...loyaltyPoints].forEach(([name]) => delete data[name]);
    data.directFlights = data.searchFlights && field("directFlights").checked;
    if (!data.searchFlights) data.origin = "";
    flexFields.forEach(name => { data[name] = field(name).disabled ? 0 : Number(field(name).value); });
    data.childrenAges = (data.searchFlights || data.searchStay) ? [...ages.querySelectorAll("input")].map(input => Number(input.value)) : [];
    submit.disabled = true; submit.textContent = "Planning your trip…";
    result.className = "empty-state"; result.replaceChildren(element("h3", "Finding your options"), element("p", "Research can take several minutes. Please keep this page open."));
    try {
      const response = await fetch("/api/trips/stream", {method:"POST", headers:{"Content-Type":"application/json"}, body:JSON.stringify(data)});
      if (!response.ok) {
        const payload = await response.json();
        showErrors(payload.validationErrors?.length ? payload.validationErrors.map(e => e.message) : [payload.message || "Unable to plan the trip."]);
        result.replaceChildren(element("h3", "We couldn't create your plan"), element("p", "Review the message and try again.")); return;
      }
      const partial = {destinationOptions: [], flights: [], hotels: [], attractions: [], warnings: []};
      const completed = {searchFlights: false, searchStay: false, searchAttractions: false};
      const reader = response.body.getReader(), decoder = new TextDecoder();
      let buffer = "", complete = false;
      const handleEvent = event => {
        if (event.type === "error") {
          showErrors([event.value || "The trip search failed. Check the application logs and try again."]);
          return false;
        }
        if (event.type === "complete") {
          complete = true;
          render(event.value, data);
          return true;
        }
        if (event.type === "destination") {
          partial.destinationOptions = event.value.items;
          partial.selectedDestination = event.value.items[0] || null;
        } else if (event.type === "flights") {
          partial.flights = event.value.items; completed.searchFlights = true;
        } else if (event.type === "stays") {
          partial.hotels = event.value.items; completed.searchStay = true;
        } else if (event.type === "attractions") {
          partial.attractions = event.value.items; completed.searchAttractions = true;
        }
        partial.warnings.push(...(event.value.warnings || []));
        render(partial, completed);
        result.append(element("p", "Other selected searches may still be in progress.", "muted"));
        return true;
      };
      while (true) {
        const chunk = await reader.read();
        buffer += decoder.decode(chunk.value, {stream: !chunk.done});
        let newline;
        while ((newline = buffer.indexOf("\n")) >= 0) {
          const line = buffer.slice(0, newline); buffer = buffer.slice(newline + 1);
          if (line && !handleEvent(JSON.parse(line))) {
            await reader.cancel();
            return;
          }
        }
        if (chunk.done) break;
      }
      if (!complete) showErrors(["The trip search ended before it completed. Check the application logs and try again."]);
    } catch {
      showErrors(["The trip search failed or the connection closed. Check the application logs and try again."]);
      if (!result.children.length) result.replaceChildren(element("h3", "Connection problem"), element("p", "Please try again."));
    } finally { submit.disabled = false; submit.textContent = "Find my trip →"; }
  });
})();
