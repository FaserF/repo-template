// Clean legacy ws-scrcpy hash fragments so old bookmarks load the PWA cleanly
if (location.hash && location.hash.startsWith("#!")) {
  history.replaceState(null, "", location.pathname + location.search);
}

if ("serviceWorker" in navigator) {
  navigator.serviceWorker.register("/sw.js", { scope: "/" }).catch(() => {});
}

// PWA Install prompt (beforeinstallprompt)
let deferredInstallPrompt = null;
const installBtn = document.getElementById("btn-install");
window.addEventListener("beforeinstallprompt", (e) => {
  e.preventDefault();
  deferredInstallPrompt = e;
  if (installBtn) installBtn.hidden = false;
});
window.addEventListener("appinstalled", () => {
  deferredInstallPrompt = null;
  if (installBtn) installBtn.hidden = true;
});
installBtn?.addEventListener("click", async () => {
  if (!deferredInstallPrompt) return;
  deferredInstallPrompt.prompt();
  await deferredInstallPrompt.userChoice.catch(() => {});
  deferredInstallPrompt = null;
  installBtn.hidden = true;
});

function showTouchRipple(clientX, clientY) {
  const el = document.createElement("div");
  el.className = "touch-ripple";
  el.style.left = clientX + "px";
  el.style.top = clientY + "px";
  document.body.appendChild(el);
  setTimeout(() => el.remove(), 300);
}

const canvas = document.getElementById("screen");
const ctx = canvas.getContext("2d");
const statusEl = document.getElementById("status");
const statusText = document.getElementById("status-text");
const dotEl = document.getElementById("dot");
const fab = document.getElementById("fab");
const menu = document.getElementById("menu");
const kbdSheet = document.getElementById("kbd-sheet");
const kbdInput = document.getElementById("kbd-input");

let deviceWidth = 1080;
let deviceHeight = 2400;
let controlWs = null;
let frameWs = null;
let frameBusy = false;
let pendingBlob = null;

function wsUrl(path) {
  const proto = location.protocol === "https:" ? "wss:" : "ws:";
  return `${proto}//${location.host}${path}`;
}

function setStatus(text, ok = false, autoHide = false) {
  statusText.textContent = text;
  dotEl.classList.toggle("ok", ok);
  statusEl.classList.remove("hidden");
  if (autoHide) {
    setTimeout(() => statusEl.classList.add("hidden"), 1800);
  }
}

async function fetchHealth() {
  try {
    const r = await fetch("/api/health", { cache: "no-store" });
    const d = await r.json();
    if (d.width && d.height) {
      deviceWidth = d.width;
      deviceHeight = d.height;
    }
  } catch (_e) {}
}

function connectControl() {
  controlWs = new WebSocket(wsUrl("/ws/control"));
  controlWs.onclose = () => setTimeout(connectControl, 1500);
}

function sendControl(payload) {
  if (controlWs && controlWs.readyState === WebSocket.OPEN) {
    controlWs.send(JSON.stringify(payload));
  }
}

async function renderBlob(blob) {
  if (frameBusy) {
    pendingBlob = blob;
    return;
  }
  frameBusy = true;
  try {
    const bmp = await createImageBitmap(blob);
    if (canvas.width !== bmp.width || canvas.height !== bmp.height) {
      canvas.width = bmp.width;
      canvas.height = bmp.height;
    }
    ctx.drawImage(bmp, 0, 0);
    bmp.close();
  } catch (_e) {}
  frameBusy = false;
  if (pendingBlob) {
    const next = pendingBlob;
    pendingBlob = null;
    renderBlob(next);
  }
}

function connectFrames() {
  if (frameWs && frameWs.readyState === WebSocket.OPEN) return;
  setStatus("Verbinde Stream…");
  frameWs = new WebSocket(wsUrl("/ws/frames"));
  frameWs.binaryType = "blob";
  let first = true;
  frameWs.onmessage = (ev) => {
    if (first) {
      first = false;
      setStatus("Verbunden (Touch aktiv)", true, true);
    }
    renderBlob(ev.data);
  };
  frameWs.onclose = () => {
    setStatus("Verbindung getrennt – reconnect…");
    setTimeout(connectFrames, 1500);
  };
}

function toDeviceCoords(clientX, clientY) {
  const rect = canvas.getBoundingClientRect();
  const canvasRatio = rect.width / Math.max(1, rect.height);
  const devRatio = deviceWidth / Math.max(1, deviceHeight);
  let renderW = rect.width;
  let renderH = rect.height;
  let offsetX = 0;
  let offsetY = 0;
  if (canvasRatio > devRatio) {
    renderW = rect.height * devRatio;
    offsetX = (rect.width - renderW) / 2;
  } else {
    renderH = rect.width / devRatio;
    offsetY = (rect.height - renderH) / 2;
  }
  const rx = Math.max(0, Math.min(1, (clientX - rect.left - offsetX) / Math.max(1, renderW)));
  const ry = Math.max(0, Math.min(1, (clientY - rect.top - offsetY) / Math.max(1, renderH)));
  return {
    x: Math.round(rx * deviceWidth),
    y: Math.round(ry * deviceHeight),
  };
}

let pointerStart = null;
let longPressTimer = null;
let longPressFired = false;

canvas.addEventListener("pointerdown", (e) => {
  canvas.setPointerCapture(e.pointerId);
  showTouchRipple(e.clientX, e.clientY);
  const pt = toDeviceCoords(e.clientX, e.clientY);
  pointerStart = { ...pt, t: Date.now() };
  longPressFired = false;
  clearTimeout(longPressTimer);
  longPressTimer = setTimeout(() => {
    if (pointerStart) {
      longPressFired = true;
      sendControl({ type: "long_press", x: pointerStart.x, y: pointerStart.y, duration_ms: 650 });
    }
  }, 550);
});

canvas.addEventListener("pointermove", (e) => {
  if (!pointerStart) return;
  const pt = toDeviceCoords(e.clientX, e.clientY);
  if (Math.hypot(pt.x - pointerStart.x, pt.y - pointerStart.y) > 28) {
    clearTimeout(longPressTimer);
  }
});

canvas.addEventListener("pointerup", (e) => {
  clearTimeout(longPressTimer);
  if (!pointerStart || longPressFired) {
    pointerStart = null;
    return;
  }
  const end = toDeviceCoords(e.clientX, e.clientY);
  const dist = Math.hypot(end.x - pointerStart.x, end.y - pointerStart.y);
  const dur = Math.max(60, Math.min(Date.now() - pointerStart.t, 1500));
  if (dist < 24) {
    sendControl({ type: "tap", x: end.x, y: end.y });
  } else {
    sendControl({ type: "swipe", x1: pointerStart.x, y1: pointerStart.y, x2: end.x, y2: end.y, duration_ms: dur });
  }
  pointerStart = null;
});

canvas.addEventListener("pointercancel", () => {
  clearTimeout(longPressTimer);
  pointerStart = null;
});

fab.addEventListener("click", () => {
  const open = !menu.hidden;
  menu.hidden = open;
  fab.setAttribute("aria-expanded", String(!open));
});

menu.querySelectorAll("[data-key]").forEach((btn) =>
  btn.addEventListener("click", () => sendControl({ type: "key", key: btn.dataset.key }))
);

document.getElementById("btn-kbd").addEventListener("click", () => {
  kbdSheet.hidden = false;
  menu.hidden = true;
  fab.setAttribute("aria-expanded", "false");
  setTimeout(() => kbdInput.focus(), 50);
});

document.getElementById("btn-paste").addEventListener("click", async () => {
  try {
    const txt = await navigator.clipboard.readText();
    if (txt) sendControl({ type: "text", text: txt });
  } catch (_e) {
    kbdSheet.hidden = false;
    kbdInput.focus();
  }
});

document.getElementById("btn-fs").addEventListener("click", () => {
  if (!document.fullscreenElement) {
    document.documentElement.requestFullscreen?.().catch(() => {});
  } else {
    document.exitFullscreen?.().catch(() => {});
  }
});

kbdSheet.addEventListener("submit", (e) => {
  e.preventDefault();
  if (kbdInput.value) {
    sendControl({ type: "text", text: kbdInput.value });
    kbdInput.value = "";
  }
});
document.getElementById("kbd-del").addEventListener("click", () => sendControl({ type: "key", key: "DEL" }));
document.getElementById("kbd-enter").addEventListener("click", () => sendControl({ type: "key", key: "ENTER" }));
document.getElementById("kbd-close").addEventListener("click", () => {
  kbdSheet.hidden = true;
  kbdInput.blur();
});

fetchHealth().then(() => {
  connectControl();
  connectFrames();
});
