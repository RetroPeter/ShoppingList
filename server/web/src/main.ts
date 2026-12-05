import { Controller } from "./controller";
import { StorageStore } from "./storage";
import { cleanBase } from "./links";
import { mountApp } from "./ui/app";
import { registerPwa } from "./pwa";
import "./style.css";
const base = cleanBase(new URL(location.origin + location.pathname));
let storage: Storage | null = null;
try {
  storage = localStorage;
} catch {
  /* Private browsing may disallow access. */
}
const controller = new Controller(base, new StorageStore(base, storage));
const app = mountApp(document.querySelector<HTMLElement>("#app")!, controller);
document.addEventListener(
  "visibilitychange",
  () => void controller.visibility(!document.hidden),
);
window.addEventListener("pagehide", () => {
  void controller.visibility(false);
});
window.addEventListener("pageshow", (e) => {
  if (e.persisted) void controller.visibility(true);
});
void registerPwa(base, (activate) => app.setUpdate(activate));
