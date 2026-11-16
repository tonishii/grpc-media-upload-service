const grid = document.getElementById("video-grid");
const search = document.getElementById("search");
const sort = document.getElementById("sort");
const refresh = document.getElementById("refresh");
const emptyState = document.getElementById("empty-state");
const notice = document.getElementById("notice");
const dialog = document.getElementById("player-dialog");
const player = document.getElementById("full-player");
const reducedMotion = window.matchMedia("(prefers-reduced-motion: reduce)");
const cards = new Map();
let videos = [];
let loaded = false;
let connected = false;
let loading = false;
let activePreview = null;

function formatSize(bytes) {
  if (bytes < 1024) return `${bytes} B`;
  const unit = bytes < 1024 ** 2 ? "KB" : bytes < 1024 ** 3 ? "MB" : "GB";
  const divisor = unit === "KB" ? 1024 : unit === "MB" ? 1024 ** 2 : 1024 ** 3;
  return `${(bytes / divisor).toLocaleString(undefined, { maximumFractionDigits: 1 })} ${unit}`;
}

function formatDuration(seconds) {
  if (!Number.isFinite(seconds)) return "Video";
  const total = Math.floor(seconds);
  const minutes = Math.floor(total / 60);
  return minutes >= 60
    ? `${Math.floor(minutes / 60)}:${String(minutes % 60).padStart(2, "0")}:${String(total % 60).padStart(2, "0")}`
    : `${minutes}:${String(total % 60).padStart(2, "0")}`;
}

function formatDate(value) {
  return new Date(value).toLocaleDateString(undefined, { month: "short", day: "numeric", year: "numeric" });
}

function stopPreview() {
  if (!activePreview) return;
  const preview = activePreview;
  activePreview = null;
  clearTimeout(preview.timer);
  preview.video.pause();
  preview.button.classList.remove("is-previewing");
  if (preview.video.readyState >= 1) preview.video.currentTime = 0;
}

function startPreview(button, video) {
  if (reducedMotion.matches || dialog.open || activePreview?.button === button) return;
  stopPreview();
  const preview = { button, video, timer: null };
  activePreview = preview;
  video.currentTime = 0;
  video.play().then(() => {
    if (activePreview !== preview) return;
    button.classList.add("is-previewing");
    preview.timer = setTimeout(stopPreview, 10000);
  }).catch(() => {
    if (activePreview === preview) stopPreview();
  });
}

function openPlayer(item, button) {
  stopPreview();
  document.getElementById("player-title").textContent = item.filename;
  document.getElementById("player-details").textContent = `${formatSize(item.size)} · ${formatDate(item.uploadedAt)}`;
  document.getElementById("player-error").hidden = true;
  const download = document.getElementById("download-video");
  download.href = item.url;
  download.download = item.filename;
  player.src = item.url;
  dialog.showModal();
  player.play().catch(() => { /* Native controls remain available if autoplay is blocked. */ });
  dialog.returnFocus = button;
}

function createCard(item) {
  const article = document.createElement("article");
  article.className = "video-card";
  // Only static markup is inserted as HTML. Filenames always use textContent.
  article.innerHTML = `<button class="video-open" type="button">
    <span class="thumbnail">
      <video muted playsinline preload="metadata" aria-hidden="true" tabindex="-1"></video>
      <span class="play-icon"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="m9 5 10 7-10 7z"/></svg></span>
      <span class="preview-label">PREVIEWING...</span>
      <span class="duration">Video</span>
    </span>
    <span class="video-info"><span class="video-title"></span><span class="video-meta"><span class="file-type"></span><span aria-hidden="true">·</span><span class="file-size"></span><span aria-hidden="true">·</span><time></time></span></span>
  </button>`;
  const button = article.querySelector("button");
  const video = article.querySelector("video");
  button.setAttribute("aria-label", `Watch ${item.filename}`);
  button.title = item.filename;
  article.querySelector(".video-title").textContent = item.filename;
  article.querySelector(".file-type").textContent = item.filename.split(".").pop().toUpperCase();
  article.querySelector(".file-size").textContent = formatSize(item.size);
  const time = article.querySelector("time");
  time.dateTime = item.uploadedAt;
  time.textContent = formatDate(item.uploadedAt);
  video.muted = true;
  video.addEventListener("loadedmetadata", () => {
    article.querySelector(".duration").textContent = formatDuration(video.duration);
  });
  video.addEventListener("timeupdate", () => {
    if (activePreview?.video === video && video.currentTime >= 10) stopPreview();
  });
  video.addEventListener("ended", () => { if (activePreview?.video === video) stopPreview(); });
  video.addEventListener("error", () => {
    article.querySelector(".duration").textContent = "Open to watch";
    if (activePreview?.video === video) stopPreview();
  });
  video.src = item.url;
  button.addEventListener("pointerenter", (event) => { if (event.pointerType !== "touch") startPreview(button, video); });
  button.addEventListener("pointerleave", () => { if (activePreview?.button === button) stopPreview(); });
  button.addEventListener("focus", () => startPreview(button, video));
  button.addEventListener("blur", () => { if (activePreview?.button === button) stopPreview(); });
  button.addEventListener("click", () => openPlayer(item, button));
  return article;
}

function render() {
  const query = search.value.trim().toLocaleLowerCase();
  const filtered = videos.filter((item) => item.filename.toLocaleLowerCase().includes(query));
  filtered.sort((a, b) => sort.value === "name" ? a.filename.localeCompare(b.filename)
    : (Date.parse(a.uploadedAt) - Date.parse(b.uploadedAt)) * (sort.value === "oldest" ? 1 : -1)
      || a.filename.localeCompare(b.filename));
  document.getElementById("video-count").textContent = query ? `${filtered.length} / ${videos.length}` : videos.length;
  const visible = new Set(filtered.map((item) => item.filename));
  for (const child of [...grid.children]) {
    if (!visible.has(child.dataset.filename)) {
      if (activePreview && child.contains(activePreview.button)) stopPreview();
      child.remove();
    }
  }
  filtered.forEach((item, index) => {
    const key = `${item.filename}:${item.size}:${item.uploadedAt}`;
    if (!cards.has(key)) {
      const card = createCard(item);
      card.dataset.filename = item.filename;
      cards.set(key, card);
    }
    const card = cards.get(key);
    if (grid.children[index] !== card) grid.insertBefore(card, grid.children[index] || null);
  });
  const currentKeys = new Set(videos.map((item) => `${item.filename}:${item.size}:${item.uploadedAt}`));
  for (const [key, card] of cards) {
    if (!currentKeys.has(key)) {
      if (activePreview && card.contains(activePreview.button)) stopPreview();
      card.remove();
      card.querySelector("video").removeAttribute("src");
      card.querySelector("video").load();
      cards.delete(key);
    }
  }
  emptyState.hidden = filtered.length > 0;
  document.getElementById("clear-search").hidden = !query;
  document.getElementById("empty-title").textContent = query ? "No videos found" : !loaded ? "Getting your videos…" : !connected ? "Couldn't load your library" : "No videos yet";
  document.getElementById("empty-description").textContent = query ? "Try another filename or clear your search."
    : !loaded ? "Connecting to the consumer's video folder."
    : !connected ? "Check that the consumer is running, then click Refresh."
    : "Send a video from a producer. It will appear here as soon as it has been saved.";
}

async function loadVideos() {
  if (loading) return;
  loading = true;
  refresh.disabled = true;
  grid.setAttribute("aria-busy", "true");
  try {
    const response = await fetch("/api/media/videos", { cache: "no-store", signal: AbortSignal.timeout(8000) });
    if (!response.ok) throw new Error(`HTTP ${response.status}`);
    const data = await response.json();
    if (!Array.isArray(data)) throw new Error("Unexpected video list");
    videos = data;
    connected = true;
    notice.hidden = true;
  } catch (error) {
    connected = false;
    notice.textContent = videos.length ? "Connection lost. Showing the last loaded videos. We'll keep trying to reconnect." : "Couldn't reach the video library. Check that the consumer server is running.";
    notice.hidden = false;
  } finally {
    loaded = true;
    loading = false;
    refresh.disabled = false;
    grid.setAttribute("aria-busy", "false");
    render();
  }
}

search.addEventListener("input", render);
sort.addEventListener("change", () => { stopPreview(); render(); });
refresh.addEventListener("click", loadVideos);
document.getElementById("clear-search").addEventListener("click", () => { search.value = ""; render(); search.focus(); });
document.getElementById("close-player").addEventListener("click", () => dialog.close());
dialog.addEventListener("click", (event) => {
  const bounds = dialog.getBoundingClientRect();
  if (event.clientX < bounds.left || event.clientX > bounds.right || event.clientY < bounds.top || event.clientY > bounds.bottom) dialog.close();
});
dialog.addEventListener("close", () => {
  player.pause();
  player.removeAttribute("src");
  player.load();
  dialog.returnFocus?.focus({ preventScroll: true });
  stopPreview();
});
player.addEventListener("error", () => { if (dialog.open) document.getElementById("player-error").hidden = false; });
document.addEventListener("visibilitychange", () => {
  if (document.hidden) stopPreview();
  else loadVideos();
});
render();
loadVideos();
setInterval(() => { if (!document.hidden) loadVideos(); }, 5000);
