const storageKey = "achievementhub.library.v1";
const library = document.querySelector("#library");
const summary = document.querySelector("#summary");
const status = document.querySelector("#status");
const template = document.querySelector("#game-template");

let games = [];
try {
  const saved = localStorage.getItem(storageKey);
  games = saved ? JSON.parse(saved) : [];
  if (!Array.isArray(games)) throw new Error("Invalid library");
} catch {
  games = [];
  status.textContent = "The saved library could not be loaded.";
}

function save(message) {
  try {
    localStorage.setItem(storageKey, JSON.stringify(games));
    status.textContent = message;
  } catch {
    status.textContent = "This browser could not save your changes.";
  }
}

function updateProgress(card, game) {
  const total = game.achievements.length;
  const earned = game.achievements.filter(achievement => achievement.earned).length;
  const percent = total ? Math.round(earned / total * 100) : 0;
  card.querySelector("progress").value = percent;
  card.querySelector(".progress-label").textContent = `${earned} of ${total} earned · ${percent}%`;
}

function updateSummary() {
  const earned = games.flatMap(game => game.achievements).filter(achievement => achievement.earned).length;
  summary.textContent = `${games.length} ${games.length === 1 ? "game" : "games"} · ${earned} earned`;
}

function addAchievementRow(card, game, achievement) {
  const row = document.createElement("li");
  const label = document.createElement("label");
  const checkbox = document.createElement("input");
  const title = document.createElement("span");
  checkbox.type = "checkbox";
  checkbox.checked = achievement.earned;
  title.textContent = achievement.title;
  checkbox.addEventListener("change", () => {
    achievement.earned = checkbox.checked;
    save("Achievement updated.");
    updateProgress(card, game);
    updateSummary();
  });
  label.append(checkbox, title);
  row.append(label);
  card.querySelector("ul").append(row);
}

function addGameCard(game) {
  const card = template.content.firstElementChild.cloneNode(true);
  card.querySelector("h2").textContent = game.title;
  card.querySelector("progress").setAttribute("aria-label", `${game.title} completion`);
  const remove = card.querySelector(".remove");
  remove.setAttribute("aria-label", `Remove ${game.title}`);
  remove.addEventListener("click", () => {
    if (!confirm(`Remove "${game.title}" and all its achievements?`)) return;
    games = games.filter(item => item !== game);
    card.remove();
    save("Game removed.");
    updateSummary();
    document.querySelector("#game-name").focus();
  });
  for (const achievement of game.achievements) addAchievementRow(card, game, achievement);
  const form = card.querySelector("form");
  const input = form.elements.namedItem("title");
  form.addEventListener("submit", event => {
    event.preventDefault();
    const title = input.value.trim();
    if (!title) return;
    const achievement = { title, earned: false };
    game.achievements.push(achievement);
    addAchievementRow(card, game, achievement);
    updateProgress(card, game);
    save("Achievement added.");
    form.reset();
    input.focus();
  });
  updateProgress(card, game);
  library.append(card);
}

document.querySelector("#game-form").addEventListener("submit", event => {
  event.preventDefault();
  const form = event.currentTarget;
  const input = form.elements.namedItem("title");
  const title = input.value.trim();
  if (!title) return;
  const game = { title, achievements: [] };
  games.push(game);
  addGameCard(game);
  save("Game added.");
  updateSummary();
  form.reset();
  input.focus();
});

for (const game of games) addGameCard(game);
updateSummary();
