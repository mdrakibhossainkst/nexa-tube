import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";

// Tauri serves the built files; port 1420 is only for `tauri dev`.
export default defineConfig({
  plugins: [react()],
  clearScreen: false,
  server: { port: 1420, strictPort: true },
  build: { target: ["es2021", "chrome105", "safari15"], chunkSizeWarningLimit: 2000 },
});
