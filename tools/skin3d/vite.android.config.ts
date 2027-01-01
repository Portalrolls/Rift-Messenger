import { defineConfig } from "vite";
export default defineConfig({
  root: __dirname,
  base: "./",
  build: { outDir: "dist", emptyOutDir: true, assetsInlineLimit: 100000000, cssCodeSplit: false, modulePreload: false,
    rollupOptions: { output: { inlineDynamicImports: true, entryFileNames: "skin.js", format: "iife", assetFileNames: "[name][extname]" } } },
});
