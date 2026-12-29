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
    const toggle = document.getElementById("theme-toggle");

    function isDark() {
      return root.dataset.theme ? root.dataset.theme === "dark" : systemTheme.matches;
    }

    function updateToggle() {
      toggle.setAttribute("aria-pressed", String(isDark()));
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
  });
})();
