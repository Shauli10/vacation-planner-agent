"use strict";
const {test} = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

async function runStream(events, setup, interact) {
  const fields = {};
  for (const [name, value] of Object.entries({
    origin: "Boston", destination: "Paris", startDate: "2099-01-01", endDate: "2099-01-02",
    adults: "1", children: "0", budgetMax: "", currency: "USD", directFlights: "",
    searchFlights: "", searchStay: "", searchAttractions: "", flexDeparture: "", flexReturn: "",
    departureDaysBefore: "0", departureDaysAfter: "0", returnDaysBefore: "0", returnDaysAfter: "0",
    loyaltyHyatt: "", loyaltyMarriott: "", loyaltyHilton: "", pointsAmex: "", pointsChase: ""
  })) fields[name] = {value, checked: name === "searchAttractions", listeners: {},
    addEventListener(type, handler) { this.listeners[type] = handler; }, checkValidity: () => true};
  if (setup) setup(fields);
  const nodes = {};
  function node(tag = "div") {
    return {tag, children: [], append(...children) { this.children.push(...children); },
      replaceChildren(...children) { this.children = children; }, addEventListener() {},
      querySelectorAll: () => [], setAttribute() {}};
  }
  for (const id of ["child-ages", "form-errors", "result-content", "submit", "origin-label", "direct-label", "flight-airports-hint", "start-date-label", "end-date-label", "flight-flexibility", "flight-search-count", "stay-loyalty"]) nodes[id] = node();
  const form = node("form");
  form.elements = {namedItem: name => fields[name]};
  form.addEventListener = (name, handler) => { if (name === "submit") form.submit = handler; };
  const document = {getElementById: id => id === "trip-form" ? form : nodes[id], createElement: node};
  const data = events.map(event => JSON.stringify(event) + "\n").join("");
  const calls = [];
  let cancelled = false;
  const window = {renderAttractionList: (container, list) => calls.push(list.map(item => item.name))};
  const response = {ok: true, body: {getReader: () => {
    let done = false;
    return {cancel: async () => { cancelled = true; }, read: async () => {
      if (done) return {done: true};
      done = true;
      return {done: false, value: new TextEncoder().encode(data)};
    }};
  }}};
  let submitted;
  const context = {
    document, window, URL, Intl, Date, TextDecoder, Number, console,
    FormData: class { *[Symbol.iterator]() { for (const [name, field] of Object.entries(fields)) yield [name, field.value]; } },
    fetch: async (url, options) => { submitted = JSON.parse(options.body); return response; }
  };
  vm.runInNewContext(fs.readFileSync(path.join(__dirname, "..", "..", "main", "resources", "static", "planner.js"), "utf8"), context);
  if (interact) interact(fields, nodes);
  await form.submit({preventDefault() {}});
  return {calls, nodes, cancelled, submitted};
}

test("streamed and completed attractions use the complete list", async () => {
  const items = Array.from({length: 9}, (_, i) => ({name: `Place ${i}`}));
  const {calls} = await runStream([
    {type: "attractions", value: {items, warnings: []}},
    {type: "complete", value: {attractions: items, warnings: []}}
  ]);
  assert.equal(calls.length, 2);
  assert.deepEqual(calls.map(call => call.length), [9, 9]);
  assert.equal(calls[0][8], "Place 8");
  assert.equal(calls[1][8], "Place 8");
});

test("completed itinerary displays meal sources and unassigned meals", async () => {
  const {nodes} = await runStream([{type: "complete", value: {warnings: [], attractions: [], dailyPlans: [{
    date: "2099-01-01", activities: [{name: "Museum", sourceUrl: "https://example.org/museum"}],
    lunch: {name: "Cafe", address: "Main Street", sourceUrl: "https://example.org/cafe", rating: 4.5, reviews: 7},
    dinner: null
  }]}}]);
  const itinerary = nodes["result-content"].children.find(child => child.children[0]?.textContent === "Suggested daily itinerary");
  const day = itinerary.children[2];
  assert.equal(day.children[0].textContent, "2099-01-01");
  assert.match(day.children[3].children[0].textContent, /Lunch: Cafe.*Main Street.*4.5/);
  assert.equal(day.children[3].children[1].href, "https://example.org/cafe");
  assert.equal(day.children[4].textContent, "Dinner: Not assigned");
});

test("stay cards show the rating and review count", async () => {
  const {nodes} = await runStream([{type: "complete", value: {warnings: [], hotels: [{
    name: "Hotel", rating: 4.2, reviews: 150, propertyType: "hotel",
    locationSummary: "Central", sourceUrl: "https://example.org/hotel", nightlyRate: 100, currency: "USD"
  }]}}], fields => {
    fields.searchAttractions.checked = false;
    fields.searchStay.checked = true;
  });
  const stays = nodes["result-content"].children.find(child => child.children[0]?.textContent === "Stays");
  assert.match(stays.children[1].children[1].textContent, /4.2 rating \(150 reviews\)/);
});

test("stay searches send loyalty details and render provider hints", async () => {
  const {submitted, nodes} = await runStream([{type: "complete", value: {warnings: [], hotels: [{
    name: "Hyatt Regency", rating: 4.2, reviews: 150, propertyType: "hotel",
    locationSummary: "Central", sourceUrl: "https://example.org/hotel", nightlyRate: 100, currency: "USD",
    loyaltyHints: ["Possible World of Hyatt membership match; verify directly."]
  }]}}], fields => {
    fields.searchAttractions.checked = false;
    fields.searchStay.checked = true;
    fields.loyaltyHyatt.checked = true;
    fields.pointsChase.value = "25000";
  });
  assert.equal(submitted.loyalty.memberships[0], "hyatt");
  assert.equal(submitted.loyalty.pointsBalances[0].program, "chase");
  assert.equal(submitted.loyalty.pointsBalances[0].points, 25000);
  assert.equal(submitted.pointsChase, undefined);
  const stays = nodes["result-content"].children.find(child => child.children[0]?.textContent === "Stays");
  assert.ok(stays.children[1].children.some(child => child.textContent?.includes("Possible World of Hyatt")));
});

test("loyalty details are not sent when stays are not selected", async () => {
  const {submitted, nodes} = await runStream([{type: "complete", value: {warnings: []}}], fields => {
    fields.loyaltyHyatt.checked = true;
    fields.pointsAmex.value = "50000";
  });
  assert.equal(nodes["stay-loyalty"].hidden, true);
  assert.equal(submitted.loyalty, null);
  assert.equal(submitted.pointsAmex, undefined);
});

test("surfaces streamed errors and cancels the stream", async () => {
  const {nodes, cancelled} = await runStream([{type: "error", value: "Planning failed."}]);
  assert.equal(cancelled, true);
  assert.equal(nodes["form-errors"].children[1].children[0].textContent, "Planning failed.");
});

test("reports a stream that ends without a completed plan", async () => {
  const {nodes} = await runStream([]);
  assert.match(nodes["form-errors"].children[1].children[0].textContent, /ended before it completed/);
});

test("sends independently selected flight date ranges and zeros disabled ranges", async () => {
  const {submitted, nodes} = await runStream([{type: "complete", value: {warnings: [], flights: []}}], fields => {
    fields.searchFlights.checked = true;
    fields.searchAttractions.checked = false;
    fields.flexDeparture.checked = true;
    fields.departureDaysBefore.value = "2";
    fields.departureDaysAfter.value = "1";
    fields.returnDaysAfter.value = "2";
  });
  assert.equal(submitted.departureDaysBefore, 2);
  assert.equal(submitted.departureDaysAfter, 1);
  assert.equal(submitted.returnDaysBefore, 0);
  assert.equal(submitted.returnDaysAfter, 0);
  assert.match(nodes["flight-search-count"].textContent, /Up to 4 flight searches/);
});

test("selecting stays and attractions switches off flights and hides flexibility", async () => {
  const {submitted, nodes} = await runStream([{type: "complete", value: {warnings: []}}], fields => {
    fields.searchFlights.checked = true;
    fields.searchAttractions.checked = false;
    fields.directFlights.checked = true;
    fields.flexDeparture.checked = true;
    fields.departureDaysBefore.value = "2";
  }, (fields, nodes) => {
    assert.equal(nodes["flight-flexibility"].hidden, false);
    fields.searchStay.checked = true;
    fields.searchStay.listeners.change();
    fields.searchAttractions.checked = true;
    fields.searchAttractions.listeners.change();
    assert.equal(fields.searchFlights.checked, false);
    assert.equal(fields.searchStay.checked, true);
    assert.equal(fields.searchAttractions.checked, true);
    assert.equal(fields.flexDeparture.disabled, true);
    assert.equal(fields.departureDaysBefore.disabled, true);
    assert.equal(nodes["flight-airports-hint"].hidden, true);
    assert.equal(nodes["start-date-label"].textContent, "Start / check-in *");
  });
  assert.equal(nodes["flight-flexibility"].hidden, true);
  assert.equal(submitted.searchFlights, false);
  assert.equal(submitted.searchStay, true);
  assert.equal(submitted.searchAttractions, true);
  assert.equal(submitted.departureDaysBefore, 0);
  assert.equal(submitted.directFlights, false);
  assert.equal(submitted.origin, "");
});

test("selecting flights clears stays and attractions and restores flight controls", async () => {
  const {submitted, nodes} = await runStream([{type: "complete", value: {warnings: []}}], fields => {
    fields.searchStay.checked = true;
    fields.flexReturn.checked = true;
    fields.returnDaysAfter.value = "2";
  }, (fields, nodes) => {
    assert.equal(nodes["flight-flexibility"].hidden, true);
    fields.searchFlights.checked = true;
    fields.searchFlights.listeners.change();
    assert.equal(fields.searchStay.checked, false);
    assert.equal(fields.searchAttractions.checked, false);
    assert.equal(fields.flexReturn.disabled, false);
    assert.equal(fields.returnDaysAfter.disabled, false);
    assert.equal(nodes["end-date-label"].textContent, "Return *");
  });
  assert.equal(nodes["flight-flexibility"].hidden, false);
  assert.equal(submitted.searchFlights, true);
  assert.equal(submitted.searchStay, false);
  assert.equal(submitted.searchAttractions, false);
  assert.equal(submitted.returnDaysAfter, 2);
});

test("the form defaults to flights alone", () => {
  const html = fs.readFileSync(path.join(__dirname, "..", "..", "main", "resources", "static", "index.html"), "utf8");
  assert.match(html, /name="searchFlights" checked/);
  assert.doesNotMatch(html, /name="searchStay" checked/);
  assert.doesNotMatch(html, /name="searchAttractions" checked/);
});
