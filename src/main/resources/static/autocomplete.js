"use strict";
(() => {
  const form = document.getElementById("trip-form");
  for (const type of ["origin", "destination"]) {
    const input = form.elements.namedItem(type);
    const list = document.getElementById(`${type}-suggestions`);
    const status = document.getElementById(`${type}-suggestion-status`);
    let timer, controller, sequence = 0;
    input.addEventListener("input", () => {
      clearTimeout(timer);
      controller?.abort();
      const current = ++sequence;
      const query = input.value.trim();
      list.replaceChildren();
      status.textContent = "";
      if (query.length < 2 || query.length > 120) return;
      timer = setTimeout(async () => {
        controller = new AbortController();
        try {
          const params = new URLSearchParams({query, type});
          const response = await fetch(`/api/location-suggestions?${params}`, {signal: controller.signal});
          const payload = await response.json();
          if (current !== sequence) return;
          if (!response.ok) {
            status.textContent = payload.message || "Suggestions unavailable; you can type a location.";
            return;
          }
          for (const suggestion of payload) {
            const option = document.createElement("option");
            option.value = suggestion.value;
            option.label = suggestion.label;
            list.append(option);
          }
          status.textContent = payload.length ? "" : "No suggestions found; you can type a location.";
        } catch (error) {
          if (current !== sequence || error.name === "AbortError") return;
          status.textContent = "Suggestions unavailable; you can type a location.";
        }
      }, 250);
    });
  }
})();
