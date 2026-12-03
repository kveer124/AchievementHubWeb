"use strict";
const $ = id => document.getElementById(id);
const placeholder = "/game-placeholder.png";
let viewVersion = 0;
let dialogVersion = 0;
let linked = false;
let visitorMode = false;
let busy = false;
let libraryGames = [];
let refreshingArtwork = false;
let retryArtworkAfter = 0;
const artworkAttempts = new Map();

function el(tag, text, cls) {
  const node = document.createElement(tag);
  if (text != null) node.textContent = text;
  if (cls) node.className = cls;
  return node;
}
function button(label, action, cls) {
  const b = el("button", label, cls);
  b.type = "button";
  b.addEventListener("click", action);
  return b;
}
function image(urls, cls) {
  const img = el("img", null, cls);
  img.alt = "";
  const choices = [...new Set([...(urls || []).filter(Boolean), placeholder])];
  img.onerror = () => { if (choices.length) img.src = choices.shift(); };
  img.src = choices.shift();
  return img;
}
function message(id, text, error = false) {
  $(id).textContent = text;
  $(id).classList.toggle("error", error);
}
async function api(path, method = "GET", body) {
  let response;
  try {
    response = await fetch("/api" + path, {
      method, cache: "no-store", headers: body === undefined ? {} : {"Content-Type":"application/json"},
      body: body === undefined ? undefined : JSON.stringify(body)
    });
  } catch { throw Error("Cannot reach AchievementHub. Check the local server and retry."); }
  if (response.status === 204) return;
  const result = await response.json().catch(() => null);
  if (!response.ok) {
    const error = Error(result?.detail || "Request failed (" + response.status + "). Please retry.");
    error.status = response.status;
    throw error;
  }
  return result;
}
function percent(game) {
  return game.completion == null ? "Not loaded" : game.completion.toFixed(2) + "%";
}
function progress(game) {
  const wrap = el("div");
  if (game.completion != null) {
    const bar = el("progress", null, "progress");
    bar.max = 100;
    bar.value = game.completion;
    bar.setAttribute("aria-label", "Achievement completion");
    wrap.append(bar);
  }
  wrap.append(el("small", "Completion · " + percent(game)));
  if (game.settings?.total != null)
    wrap.append(el("p", game.settings.completed + " of " + game.settings.total + " achievements completed"));
  return wrap;
}
const date = timestamp => new Date(timestamp).toLocaleString();
function card(game) {
  const link = el("a", null, "card");
  link.href = "#game/" + game.id;
  link.id = "card-" + game.id;
  const body = el("div", null, "pad");
  body.append(el("span", game.manual ? manualPlatform(game) : "Steam", "eyebrow"), el("h3", game.title), progress(game));
  if (game.syncError) body.append(el("p", game.syncError, "error"));
  const cover = image(game.metadata.artwork);
  cover.loading = "lazy";
  link.append(cover, body);
  return link;
}
function renderLibrary() {
  const query = $("library-query").value.trim().toLowerCase();
  const matches = libraryGames.filter(game => game.title.toLowerCase().includes(query));
  $("library-match-count").textContent = query ? matches.length + " of " + libraryGames.length + " games" : "";
  $("cards").replaceChildren(...matches.map(card));
  if (matches.length) return;
  const empty = el("div", null, "panel empty");
  if (query) {
    empty.append(el("h3", "No games match your search"), button("Clear search", () => {
      $("library-query").value = "";
      $("library-query").focus();
      renderLibrary();
    }));
  } else {
    empty.append(el("h3", "Your library is empty"), el("p", "Search Steam above or add a manual game to get started."));
  }
  $("cards").append(empty);
}
$("library-query").addEventListener("input", renderLibrary);

async function refreshLibraryArtwork() {
  if (refreshingArtwork || Date.now() < retryArtworkAfter) return;
  refreshingArtwork = true;
  try {
    while (!$("dashboard").hidden && !document.hidden) {
      const now = Date.now();
      const game = libraryGames.find(item => !item.manual &&
        (!item.metadata.fetchedAt || Date.parse(item.metadata.fetchedAt) < now - 86400000) &&
        (artworkAttempts.get(item.id) || 0) < now - 600000);
      if (!game) break;
      artworkAttempts.set(game.id, now);
      try {
        const metadata = await api("/games/" + game.id + "/artwork");
        const current = libraryGames.find(item => item.id === game.id);
        if (current && metadata.fetchedAt) {
          current.metadata = metadata;
          const cover = $("card-" + game.id)?.querySelector("img");
          if (cover) cover.replaceWith(image(metadata.artwork));
        }
      } catch (err) {
        if (err.status !== 404) {
          retryArtworkAfter = Date.now() + 60000;
          break;
        }
      }
      await new Promise(resolve => setTimeout(resolve, 350));
    }
  } finally {
    refreshingArtwork = false;
  }
}

const browserLibraryKey = "achievementhub.visitor-library.v1";
let browserLibraryReady;
async function prepareLibrary() {
  if (!browserLibraryReady) {
    browserLibraryReady = (async () => {
      const account = await api("/account");
      if (account.restoreBrowserLibrary) {
        let saved;
        try { saved = JSON.parse(localStorage.getItem(browserLibraryKey) ?? "[]"); }
        catch { saved = []; }
        await api("/browser-library", "PUT", saved);
      }
      return account;
    })().finally(() => { browserLibraryReady = null; });
  }
  return browserLibraryReady;
}
async function saveBrowserLibrary() {
  const games = await api("/browser-library");
  try { localStorage.setItem(browserLibraryKey, JSON.stringify(games)); }
  catch { return "Browser storage is unavailable or full. These games are saved for this session only."; }
  return "";
}

async function load(quiet = false) {
  const version = ++viewVersion;
  const gameId = location.hash.match(/^#game\/([a-zA-Z0-9-]+)$/)?.[1];
  $("dashboard").hidden = !!gameId;
  $("detail").hidden = !gameId;
  if (!quiet) {
    message("notice", "");
    (gameId ? $("detail") : $("cards")).replaceChildren(el("p", "Loading…"));
  }
  try {
    const account = await prepareLibrary();
    const data = await api(gameId ? "/games/" + gameId : "/games?sort=" + $("sort").value);
    if (version !== viewVersion) return;
    linked = !!account.steamId;
    visitorMode = account.visitorMode;
    $("account").textContent = linked ? "Steam account" : visitorMode ? "Enter Steam ID" : "Link Steam account";
    $("refresh").disabled = !linked || busy;
    $("syncTime").textContent = account.lastSync ? "Last synced " + date(account.lastSync) :
      linked ? "Waiting for first successful sync" : "Link Steam to sync your achievements";
    if (gameId) {
      let catalog = [], warning = "";
      if (!data.manual && data.achievements == null) {
        try { catalog = await api("/games/" + gameId + "/catalog"); }
        catch (err) { warning = err.message; }
      }
      if (version === viewVersion) renderDetail(data, catalog, warning);
    } else {
      document.title = "Game library · AchievementHub";
      $("totals").textContent = data.length + (data.length === 1 ? " game tracked" : " games tracked") + "   /   " +
        data.filter(g => g.completion === 100).length + " completed";
      libraryGames = data;
      $("library-search").hidden = false;
      renderLibrary();
      void refreshLibraryArtwork();
    }
  } catch (err) {
    if (version !== viewVersion) return;
    message("notice", err.message, true);
    if (!quiet) {
      if (!gameId) $("library-search").hidden = true;
      const actions = el("div", null, "tools");
      actions.append(button("Retry", () => load()));
      if (gameId) actions.append(button("Back to library", () => location.hash = "library"));
      (gameId ? $("detail") : $("cards")).replaceChildren(actions);
    }
  }
}
function modal(title) {
  const version = ++dialogVersion;
  $("dialogTitle").textContent = title;
  $("body").replaceChildren();
  message("feedback", "");
  if (!$("dialog").open) $("dialog").showModal();
  return version;
}
function entryForm(label, submit, action, max = 150) {
  const form = el("form", null, "stack");
  const field = el("label", label);
  const input = el("input");
  field.className = "stack";
  input.required = true;
  input.maxLength = max;
  field.append(input);
  form.append(field, el("button", submit, "primary"));
  form.onsubmit = event => {
    event.preventDefault();
    if (input.value.trim()) action(input.value.trim());
  };
  return form;
}
async function mutate(operation, success) {
  if (busy) return;
  busy = true;
  ++viewVersion;
  const inDialog = $("dialog").open;
  const target = inDialog ? "feedback" : "notice";
  message(target, "Saving…");
  $("refresh").disabled = true;
  try {
    const account = await prepareLibrary();
    const result = await operation();
    const storageWarning = account.visitorMode ? await saveBrowserLibrary() : "";
    if (inDialog) $("dialog").close();
    await load();
    message("notice", [result?.message || success, result?.importWarning, storageWarning].filter(Boolean).join(" "), !!(result?.importWarning || storageWarning));
  } catch (err) { message($("dialog").open ? "feedback" : "notice", err.message, true); }
  finally { busy = false; $("refresh").disabled = !linked; }
}
$("close").onclick = () => $("dialog").close();
$("dialog").onclose = () => ++dialogVersion;
function manualPlatform(game) {
  return game.settings?.epic ? "Epic Games Store" : "Manual";
}
function manualForm(game) {
  const form = el("form", null, "stack");
  function field(parent, text, type, value) {
    const label = el("label", text);
    const input = el("input");
    input.type = type;
    if (type === "checkbox") input.checked = !!value;
    else {
      label.className = "stack";
      input.value = value ?? "";
    }
    label.append(input);
    parent.append(label);
    return input;
  }
  const title = game ? null : field(form, "Game title", "text", "");
  if (title) { title.required = true; title.maxLength = 150; }
  const epic = field(form, "Epic Games Store ", "checkbox", game?.settings?.epic);
  const useCounts = field(form, "Track by achievement totals ", "checkbox", game?.settings?.total != null);
  const counts = el("div", null, "stack");
  const completed = field(counts, "Achievements completed", "number", game?.settings?.completed ?? 0);
  const total = field(counts, "Total achievements", "number", game?.settings?.total ?? 0);
  for (const input of [total, completed]) {
    input.min = 0;
    input.max = 2147483647;
    input.step = 1;
    input.required = true;
  }
  function toggleCounts() {
    counts.hidden = !useCounts.checked;
    completed.disabled = total.disabled = !useCounts.checked;
  }
  useCounts.onchange = toggleCounts;
  toggleCounts();
  form.append(counts, el("button", game ? "Save tracking settings" : "Add game", "primary"));
  form.onsubmit = event => {
    event.preventDefault();
    const settings = {epic:epic.checked, completed:useCounts.checked ? completed.valueAsNumber : null,
      total:useCounts.checked ? total.valueAsNumber : null};
    if (settings.completed > settings.total) {
      message("feedback", "Completed achievements cannot exceed the total.", true);
      return;
    }
    if (game) mutate(() => api("/games/" + game.id + "/manual-settings", "PUT", settings), "Tracking settings saved.");
    else if (title.value.trim()) mutate(() => api("/games", "POST", {title:title.value.trim(), settings}), "Manual game added.");
  };
  return form;
}
$("manual").onclick = () => {
  modal("Add manual game");
  $("body").append(manualForm());
};
function profileGames(html) {
  // Template contents are inert. No scripts from the saved page run or leave this browser.
  const page = document.createElement("template");
  page.innerHTML = html;
  const games = new Map();
  for (const link of page.content.querySelectorAll("a[href]")) {
    let url;
    try { url = new URL(link.getAttribute("href"), "https://steamcommunity.com"); }
    catch { continue; }
    let match;
    if (url.hostname === "store.steampowered.com") match = url.pathname.match(/^\/app\/(\d+)(?:\/([^/]+))?/);
    if (url.hostname === "steamcommunity.com") match = url.pathname.match(/^\/(?:app|stats)\/(\d+)(?:\/|$)|^\/(?:id|profiles)\/[^/]+\/stats\/(\d+)(?:\/|$)/);
    if (!match) continue;
    const appId = Number(match[1] || match[2]);
    if (!Number.isInteger(appId) || appId < 1 || appId > 2147483647) continue;
    const explicit = [link.textContent, link.querySelector("img[alt]")?.alt, link.getAttribute("title")]
      .map(value => value?.trim())
      .find(value => value && !/^(store (page|link)|view( in)? store|view stats|achievements?|personal achievements?|play|details?|community hub)$/i.test(value));
    let slug;
    if (url.hostname === "store.steampowered.com" && match[2])
      slug = url.pathname.split("/")[3].replace(/_/g, " ");
    const title = explicit || slug;
    if (title && (!games.has(appId) || (explicit && url.hostname === "store.steampowered.com")))
      games.set(appId, {appId, title: title.slice(0, 300)});
  }
  return [...games.values()];
}

$("importProfile").onclick = () => {
  modal("Import Steam profile games");
  if (!linked) {
    $("body").append(el("p", "Link your Steam account first."));
    return;
  }
  const form = el("form", null, "stack");
  const description = el("p", "In Chrome, open your Steam profile’s Games → All Games tab and scroll until all titles are loaded. Press ⌘S (Mac) or Ctrl+S (Windows), choose Webpage, HTML Only, then select the saved file below.");
  const label = el("label", "Saved Steam games page");
  const file = el("input");
  file.type = "file";
  file.accept = ".html,.htm,text/html";
  file.required = true;
  label.append(file);
  form.append(description, label);
  $("body").append(form);
  file.onchange = async () => {
    form.querySelector(".import-preview")?.remove();
    const selected = file.files[0];
    if (!selected) return;
    message("feedback", "Reading saved page…");
    try {
      const games = profileGames(await selected.text());
      if (file.files[0] !== selected || !form.isConnected) return;
      if (!games.length) throw Error("No Steam game links were found. Save the All Games tab after its list loads.");
      const preview = el("div", null, "stack import-preview");
      const names = el("details");
      names.append(el("summary", "Review " + games.length + " games"));
      const list = el("ul");
      list.append(...games.map(game => el("li", game.title)));
      names.append(list);
      preview.append(names, button("Import games", () => mutate(async () => {
        const result = await api("/games/import-profile", "POST", games);
        return {message: result.added + " new games added. Select Sync with Steam to load their achievements."};
      }, ""), "primary"));
      form.append(preview);
      message("feedback", "");
    } catch (err) { message("feedback", err.message, true); }
  };
};
$("account").onclick = () => {
  modal(linked ? "Manage Steam account" : visitorMode ? "Enter Steam ID" : "Link Steam account");
  if (visitorMode) $("body").append(el("p", "This loads public Steam progress. Games you add are saved in this browser."));
  $("body").append(entryForm("Steam profile URL, vanity name, or SteamID64", linked ? "Switch account" : "Link account",
    profile => mutate(() => api("/account","PUT",{profile}), "Steam account linked."), 250));
  if (linked) $("body").append(button("Unlink account", () => {
    if (confirm("Unlink Steam and remove this account’s automatically imported games and saved unlocks?")) mutate(() => api("/account","DELETE"), "Account unlinked.");
  }));
};
async function search(query) {
  const version = modal("Steam search results");
  message("feedback", "Searching Steam…");
  try {
    const hits = await api("/search?q=" + encodeURIComponent(query));
    if (dialogVersion !== version) return;
    const list = el("div", null, "stack");
    for (const hit of hits) {
      const b = button("", () => preview(hit, query), "match");
      b.append(image([hit.thumbnail]), el("span", hit.title));
      list.append(b);
    }
    $("body").append(list);
    message("feedback", hits.length ? "Choose a match to preview its edition." : "No matching games. Try another name.");
  } catch (err) { if (dialogVersion === version) message("feedback", err.message, true); }
}
async function preview(hit, query) {
  const version = modal(hit.title);
  $("body").append(button("Back to matches", () => search(query)));
  message("feedback", "Loading game details…");
  try {
    const meta = await api("/search/" + hit.choice);
    if (version !== dialogVersion) return;
    const box = el("div", null, "stack");
    box.append(image(meta.artwork, "cover"), el("p", [meta.type, meta.parent, meta.developer, meta.released].filter(Boolean).join(" · ")),
      button("Add to library", () => mutate(() => api("/games", "POST", {choice:hit.choice}), "Game added."), "primary"));
    $("body").append(box);
    message("feedback", "");
  } catch (err) { if (version === dialogVersion) message("feedback", err.message, true); }
}
$("search").onsubmit = event => { event.preventDefault(); search($("query").value.trim()); };
$("sort").onchange = () => load();
$("refresh").onclick = async () => {
  if (busy) return;
  busy = true;
  $("refresh").disabled = true;
  message("notice", "Importing your Steam library and syncing achievements…");
  try {
    const results = await api("/sync", "POST", {});
    await load();
    const failed = results.filter(row => !row.success);
    const games = results.filter(row => row.id);
    const count = games.filter(row => row.success).length;
    message("notice", (games.length ? count + " of " + games.length + " games synced." : "No Steam games to sync.") +
      (failed.length ? "\n" + [...new Set(failed.map(row => row.message))].join("\n") : ""), !!failed.length);
  } catch (err) { message("notice", err.message, true); }
  finally { busy = false; $("refresh").disabled = !linked; }
};
function renderDetail(game, catalog, warning) {
  document.title = game.title + " · AchievementHub";
  const root = $("detail");
  const back = el("a", "← Game library", "back");
  back.href = "#library";
  const head = el("div", null, "detailhead");
  const info = el("div");
  info.append(el("span", game.manual ? manualPlatform(game) : "Steam · " + game.metadata.type, "eyebrow"), el("h1", game.title),
    el("p", [game.metadata.parent, game.metadata.developer, game.metadata.released].filter(Boolean).join(" · ")), progress(game));
  if (game.lastSync) info.append(el("small", "Last synced " + date(game.lastSync)));
  head.append(image(game.metadata.artwork, "cover"), info);
  const header = el("div", null, "bar");
  header.append(el("h2", "Achievements"), button("Remove game", () => {
    if (confirm("Remove " + game.title + " from your library?")) mutate(async () => {
      await api("/games/" + game.id, "DELETE"); location.hash = "library";
    }, "Game removed.");
  }));
  root.replaceChildren(back, head, header);
  if (game.syncError || warning) root.append(el("p", [game.syncError, warning].filter(Boolean).join(" · "), "error"));
  if (game.manual) {
    root.append(button("Edit tracking settings", () => {
      modal("Edit tracking settings");
      $("body").append(manualForm(game));
    }));
    if (game.settings?.total != null) return;
  }
  const rows = game.achievements || catalog.map(definition => ({name:definition.name, unlocked:null, definition}));
  const manualRows = rows.map(row => ({name:row.name, unlocked:row.unlocked}));
  function save(rows) { return mutate(() => api("/games/" + game.id + "/achievements", "PUT", rows), "Achievements saved."); }
  if (game.manual) {
    root.append(button("Add achievement", () => {
      modal("Add achievement");
      $("body").append(entryForm("Achievement name", "Save achievement", name => save([...manualRows, {name, unlocked:false}])));
    }));
  }
  const list = el("div", null, "stack");
  rows.forEach((row, index) => {
    const item = el("div", null, "achievement");
    const def = row.definition;
    if (game.manual) {
      const checkbox = el("input");
      checkbox.type = "checkbox";
      checkbox.checked = row.unlocked;
      checkbox.setAttribute("aria-label", row.name);
      checkbox.onchange = () => {
        const checked = checkbox.checked;
        checkbox.checked = row.unlocked;
        save(manualRows.map((r,i) => i === index ? {...r, unlocked:checked} : r));
      };
      item.append(checkbox);
    } else if (def?.icon || def?.lockedIcon) item.append(image([row.unlocked ? def.icon : def.lockedIcon, def.icon]));
    const text = el("div");
    text.append(el("small", row.unlocked == null ? "Progress unavailable" : row.unlocked ? "Unlocked" : "Locked", "eyebrow"), el("h3", row.name));
    if (def?.description) text.append(el("p", def.description));
    const details = [row.unlockedAt && date(row.unlockedAt), def?.globalPercent != null && def.globalPercent + "% of Steam players"].filter(Boolean);
    if (details.length) text.append(el("small", details.join(" · ")));
    item.append(text); list.append(item);
  });
  if (!rows.length && !warning) list.append(el("p", game.manual ? "Add your first achievement to start tracking." :
    game.syncError ? "No saved achievements available." : "Steam lists no achievements for this game."));
  root.append(list);
}
window.onhashchange = () => load();
setInterval(() => {
  if (!document.hidden && !busy && !$("dialog").open && !["INPUT","SELECT","BUTTON","A"].includes(document.activeElement.tagName)) load(true);
}, 60000);
load();

document.addEventListener("visibilitychange", () => {
  if (!document.hidden) void refreshLibraryArtwork();
});
