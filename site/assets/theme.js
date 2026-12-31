(() => {
  const root = document.documentElement;
  const preferenceKey = "geeb-theme";
  const systemTheme = window.matchMedia("(prefers-color-scheme: dark)");

  try {
    const saved = localStorage.getItem(preferenceKey);
    if (saved === "light" || saved === "dark") {
      root.dataset.theme = saved;
    }
  } catch {
    // The system theme still works when storage is unavailable.
  }

  document.addEventListener("DOMContentLoaded", () => {
    const announcement = document.querySelector(".announcement");
    const dismissalKey = "geeb-dismissed-v1.0.1";
    // Two weeks after publication, independent of the visitor’s first visit.
    const expires = Date.parse("2027-01-14T19:04:16Z");
    if (Date.now() < expires) {
      announcement.hidden = false;
      try {
        announcement.hidden = localStorage.getItem(dismissalKey) === "1";
      } catch {
        // Dismissal still works for this visit.
      }
      announcement.querySelector("button").addEventListener("click", () => {
        announcement.hidden = true;
        document.querySelector(".brand").focus({ preventScroll: true });
        try {
          localStorage.setItem(dismissalKey, "1");
        } catch {
          // Storage is optional.
        }
      });
    }

    const toggle = document.getElementById("theme-toggle");

    function isDark() {
      return root.dataset.theme ? root.dataset.theme === "dark" : systemTheme.matches;
    }

    function updateToggle() {
      const dark = isDark();
      toggle.classList.toggle("show-sun", dark);
      toggle.querySelector("span").textContent = dark ? "Light theme" : "Dark theme";
    }

    toggle.addEventListener("click", () => {
      root.dataset.theme = isDark() ? "light" : "dark";
      updateToggle();
      try {
        localStorage.setItem(preferenceKey, root.dataset.theme);
      } catch {
        // The choice still applies to the current page.
      }
    });

    systemTheme.addEventListener("change", updateToggle);
    updateToggle();
    toggle.hidden = false;

    const menu = document.querySelector(".menu-toggle");
    const nav = document.getElementById("page-nav");
    const closeMenu = () => menu.setAttribute("aria-expanded", "false");

    menu.hidden = false;
    menu.addEventListener("click", () => {
      menu.setAttribute("aria-expanded", String(menu.getAttribute("aria-expanded") !== "true"));
    });
    document.addEventListener("click", (event) => {
      if (!menu.contains(event.target)) closeMenu();
    });
    document.addEventListener("focusin", (event) => {
      if (!menu.contains(event.target) && !nav.contains(event.target)) closeMenu();
    });
    document.addEventListener("keydown", (event) => {
      if (event.key === "Escape" && menu.getAttribute("aria-expanded") === "true") {
        closeMenu();
        menu.focus();
      }
    });
    window.matchMedia("(max-width: 46rem)").addEventListener("change", closeMenu);
  });
})();
