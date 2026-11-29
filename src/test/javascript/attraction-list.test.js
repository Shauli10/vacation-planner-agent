"use strict";
const {test} = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

function setup() {
  const document = {createElement: tag => ({
    tag, children: [], append(child) { this.children.push(child); },
    addEventListener(event, callback) { this[event] = callback; }
  })};
  const window = {};
  vm.runInNewContext(fs.readFileSync(path.join(__dirname, "..", "..", "main", "resources", "static", "attraction-list.js"), "utf8"), {document, window, URL});
  return {render: window.renderAttractionList, container: document.createElement("section")};
}

test("renders all attractions in source order with optional metadata", () => {
  const {render, container} = setup();
  render(container, [
    {name: "First", category: "Museum", rating: 4.7, reviews: 1200, description: "<b>Art</b>", imageUrl: "https://images.example/a", sourceUrl: "https://example.org/a"},
    {name: "Second", imageUrl: "javascript:alert(1)", sourceUrl: "javascript:alert(1)"}
  ]);
  assert.match(container.children[0].textContent, /Order reflects search results or preference matching/);
  assert.match(container.children[0].textContent, /Suitability.*not verified/);
  const first = container.children[1], second = container.children[2];
  assert.equal(first.children[0].tag, "img");
  assert.equal(first.children[0].referrerPolicy, "no-referrer");
  assert.equal(first.children[1].children[0].textContent, "First");
  assert.match(first.children[1].children[1].textContent, /4.7 \/ 5/);
  assert.equal(first.children[1].children[2].textContent, "<b>Art</b>");
  assert.equal(first.children[1].children[3].href, "https://example.org/a");
  assert.equal(second.children[0].children[0].textContent, "Second");
  assert.equal(second.children[0].children[1].textContent, "Rating unknown");
  first.children[0].error();
  assert.equal(first.children[0].hidden, true);
});

test("shows empty and does not display insecure images or credentialed URLs", () => {
  const {render, container} = setup();
  render(container, []);
  assert.equal(container.children[1].textContent, "No attractions available.");
  const second = setup();
  second.render(second.container, [{name: "Place", imageUrl: "http://example.org/image", sourceUrl: "https://user:pass@example.org/"}]);
  assert.equal(second.container.children[1].children.length, 1);
  assert.equal(second.container.children[1].children[0].children.length, 2);
});
