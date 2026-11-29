"use strict";
(() => {
  function element(tag, text, className) {
    const node = document.createElement(tag);
    if (text != null) node.textContent = text;
    if (className) node.className = className;
    return node;
  }

  function publicUrl(value, image = false) {
    if (typeof value !== "string" || !value) return null;
    try {
      const url = new URL(value);
      if (!(image ? url.protocol === "https:" : ["http:", "https:"].includes(url.protocol)) ||
          !url.hostname || url.username || url.password) return null;
      return url.href;
    } catch { return null; }
  }

  window.renderAttractionList = (container, attractions) => {
    container.append(element("p", "Order reflects search results or preference matching. Suitability, availability, opening hours and prices for your dates are not verified.", "muted"));
    if (!attractions.length) {
      container.append(element("p", "No attractions available."));
      return;
    }
    for (const attraction of attractions) {
      const item = element("article", null, "attraction-item");
      const imageUrl = publicUrl(attraction.imageUrl, true);
      if (imageUrl) {
        const image = element("img", null, "attraction-image");
        image.src = imageUrl;
        image.alt = "";
        image.loading = "lazy";
        image.referrerPolicy = "no-referrer";
        image.addEventListener("error", () => { image.hidden = true; });
        item.append(image);
      }
      const details = element("div", null, "attraction-details");
      details.append(element("h4", attraction.name));
      const rating = Number.isFinite(attraction.rating) && attraction.rating >= 0 && attraction.rating <= 5
        ? `${attraction.rating.toFixed(1)} / 5${Number.isInteger(attraction.reviews) && attraction.reviews >= 0 ? ` (${attraction.reviews.toLocaleString()} reviews)` : ""}`
        : "Rating unknown";
      details.append(element("p", [attraction.category, rating].filter(Boolean).join(" · ")));
      if (attraction.description) details.append(element("p", attraction.description));
      const source = publicUrl(attraction.sourceUrl);
      if (source) {
        const anchor = element("a", "Attraction source");
        anchor.href = source;
        anchor.target = "_blank";
        anchor.rel = "noopener noreferrer";
        details.append(anchor);
      }
      item.append(details);
      container.append(item);
    }
  };
})();
