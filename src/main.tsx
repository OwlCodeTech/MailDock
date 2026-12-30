import React from "react";
import ReactDOM from "react-dom/client";
import App from "./App";
import { hydrateThemeFromCache } from "./lib/theme";
import "./styles.css";

hydrateThemeFromCache();

ReactDOM.createRoot(document.getElementById("root") as HTMLElement).render(
  <React.StrictMode>
    <App />
  </React.StrictMode>
);
