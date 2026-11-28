"use strict";
const {test} = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

async function runStream(events) {
  const fields = {};
  for (const [name, value] of Object.entries({
    origin: "Boston", destination: "Paris", startDate: "2099-01-01", endDate: "2099-01-02",
    adults: "1", children: "0", budgetMax: "", currency: "USD", directFlights: "",
    searchFlights: "", searchStay: "", searchAttractions: ""
  })) fields[name] = {value, checked: name === "searchAttractions", addEventListener() {}, checkValidity: () => true};
  const nodes = {};
  function node(tag = "div") {
    return {tag, children: [], append(...children) { this.children.push(...children); },
      replaceChildren(...children) { this.children = children; }, addEventListener() {},
      querySelectorAll: () => [], setAttribute() {}};
  }
  for (const id of ["child-ages", "form-errors", "result-content", "submit", "origin-label", "direct-label"]) nodes[id] = node();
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
  const context = {
    document, window, URL, Intl, Date, TextDecoder, Number, console,
    FormData: class { *[Symbol.iterator]() { for (const [name, field] of Object.entries(fields)) yield [name, field.value]; } },
    fetch: async () => response
  };
  vm.runInNewContext(fs.readFileSync(path.join(__dirname, "..", "..", "main", "resources", "static", "planner.js"), "utf8"), context);
  await form.submit({preventDefault() {}});
  return {calls, nodes, cancelled};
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

test("surfaces streamed errors and cancels the stream", async () => {
  const {nodes, cancelled} = await runStream([{type: "error", value: "Planning failed."}]);
  assert.equal(cancelled, true);
  assert.equal(nodes["form-errors"].children[1].children[0].textContent, "Planning failed.");
});

test("reports a stream that ends without a completed plan", async () => {
  const {nodes} = await runStream([]);
  assert.match(nodes["form-errors"].children[1].children[0].textContent, /ended before it completed/);
});
