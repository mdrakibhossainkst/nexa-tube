import React from "react";
import ReactDOM from "react-dom/client";
import App from "./App";
import { loadStores } from "./lib/store";
import "./styles.css";

// Right-click menu of the web view is replaced by our own menus.
window.addEventListener("contextmenu", (e) => { if (!(e.target as HTMLElement)?.closest("input, .selectable")) e.preventDefault(); });

loadStores().finally(() => {
  ReactDOM.createRoot(document.getElementById("root")!).render(<App />);
});
