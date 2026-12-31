import React from "react";
import ReactDOM from "react-dom/client";
import App from "./App";
import { DesktopNotifyPopup } from "./components/DesktopNotifyPopup";
import { hydrateThemeFromCache } from "./lib/theme";
import "./styles.css";

const isNotifyPopup =
  new URLSearchParams(window.location.search).get("view") === "notify-popup";

if (isNotifyPopup) {
  document.documentElement.setAttribute("data-popup-window", "true");
}

hydrateThemeFromCache();

ReactDOM.createRoot(document.getElementById("root") as HTMLElement).render(
  <React.StrictMode>
    {isNotifyPopup ? <DesktopNotifyPopup /> : <App />}
  </React.StrictMode>
);
