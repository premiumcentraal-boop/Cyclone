/// <reference types="vite/client" />

import { actionButton, emptyState } from "../ui/components.js";
import { el, link } from "../ui/dom.js";

export function createEmployeeBadgesView(
  configuredUrl = import.meta.env?.VITE_EMPLOYEE_BADGE_PANEL_URL,
  glassOrigin = location.origin,
): HTMLElement {
  const view = el("section", "cc-employee-badges");
  let url: URL | undefined;
  try {
    if (configuredUrl) url = new URL(configuredUrl);
  } catch {
    // Report invalid configuration the same way as an absent endpoint.
  }
  if (!url || url.protocol !== "http:" || url.hostname !== "127.0.0.1" || !url.port ||
      url.username || url.password || url.origin === glassOrigin) {
    view.append(emptyState({
      icon: "plug",
      title: "Employee badge generator unavailable",
      body: "Configure the local badge panel for this Glass build.",
    }));
    return view;
  }

  const frame = el("iframe", "cc-employee-badges-frame");
  frame.title = "Employee ID badge generator";
  frame.referrerPolicy = "no-referrer";
  frame.setAttribute("sandbox", "allow-scripts allow-same-origin allow-forms allow-downloads allow-popups");
  frame.src = url.href;

  const open = link("Open in browser", url.href, "btn");
  open.target = "_blank";
  open.rel = "noopener noreferrer";
  const reload = actionButton("Reload generator", { icon: "refresh" });
  reload.addEventListener("click", () => { frame.src = url.href; });
  const actions = el("div", "cc-actions");
  actions.append(open, reload, el("p", "cc-hint", "If the generator is offline, start your local badge studio and reload it here."));
  view.append(actions, frame);
  return view;
}
