import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import "./index.css";
import App from "./App";
import { recorder } from "./app/recording";
import { keepForOffline } from "./app/update";

recorder.open();
if (import.meta.env.PROD) keepForOffline();

createRoot(document.getElementById("root")!).render(
  <StrictMode>
    <App />
  </StrictMode>,
);
