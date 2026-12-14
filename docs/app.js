(function () {
  var SUPPORTED = ["zh", "en", "zh-TW", "ja"];
  var STORAGE_KEY = "uvk10_manual_lang";

  function detectLang() {
    try {
      var saved = localStorage.getItem(STORAGE_KEY);
      if (saved && SUPPORTED.indexOf(saved) !== -1) {
        return saved;
      }
    } catch (e) {}
    var nav = (navigator.language || "zh").toLowerCase();
    if (nav.indexOf("ja") === 0) return "ja";
    if (nav.indexOf("zh-tw") === 0 || nav.indexOf("zh-hk") === 0 || nav.indexOf("zh-hant") === 0) {
      return "zh-TW";
    }
    if (nav.indexOf("zh") === 0) return "zh";
    return "en";
  }

  function setLang(lang) {
    if (SUPPORTED.indexOf(lang) === -1) lang = "zh";
    document.documentElement.setAttribute("data-lang", lang);
    document.documentElement.setAttribute("lang", lang);
    try {
      localStorage.setItem(STORAGE_KEY, lang);
    } catch (e) {}

    var btns = document.querySelectorAll(".lang-btn");
    for (var i = 0; i < btns.length; i++) {
      var active = btns[i].getAttribute("data-set-lang") === lang;
      btns[i].classList.toggle("active", active);
      btns[i].setAttribute("aria-pressed", active ? "true" : "false");
    }

    var searchInput = document.getElementById("app-search");
    if (searchInput) {
      var ph = searchInput.getAttribute("data-ph-" + lang.toLowerCase());
      if (ph) searchInput.setAttribute("placeholder", ph);
    }
    updateAppFilter();
  }

  var currentFilter = "all";

  function updateAppFilter() {
    var searchInput = document.getElementById("app-search");
    var q = searchInput ? searchInput.value.trim().toLowerCase() : "";
    var cards = document.querySelectorAll(".app-card");
    var visible = 0;
    for (var i = 0; i < cards.length; i++) {
      var card = cards[i];
      var isK10 = card.getAttribute("data-k10") === "1";
      var isRec = card.getAttribute("data-rec") === "1";
      var hay = (card.getAttribute("data-search") || "").toLowerCase();

      var matchCat =
        currentFilter === "all" ||
        (currentFilter === "k10" && isK10) ||
        (currentFilter === "rec" && isRec);
      var matchQuery = !q || hay.indexOf(q) !== -1;

      var show = matchCat && matchQuery;
      card.hidden = !show;
      if (show) visible++;
    }

    var countEls = document.querySelectorAll(".app-visible-count");
    for (var j = 0; j < countEls.length; j++) {
      countEls[j].textContent = String(visible);
    }
  }

  document.addEventListener("DOMContentLoaded", function () {
    var langBtns = document.querySelectorAll(".lang-btn");
    for (var i = 0; i < langBtns.length; i++) {
      langBtns[i].addEventListener("click", function () {
        setLang(this.getAttribute("data-set-lang"));
      });
    }

    var filterBtns = document.querySelectorAll(".filter-btn");
    for (var j = 0; j < filterBtns.length; j++) {
      filterBtns[j].addEventListener("click", function () {
        currentFilter = this.getAttribute("data-filter") || "all";
        for (var k = 0; k < filterBtns.length; k++) {
          filterBtns[k].classList.toggle("active", filterBtns[k] === this);
        }
        updateAppFilter();
      });
    }

    var searchInput = document.getElementById("app-search");
    if (searchInput) {
      searchInput.addEventListener("input", updateAppFilter);
    }

    setLang(detectLang());
  });
})();
