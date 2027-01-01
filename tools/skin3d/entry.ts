// Android-обёртка Mine3D Embedded: WebView вызывает window.rift.*, ответы — через RiftSkin (JS-мост).
import { SkinViewEngine, createSkinAnimation } from "../src/index.ts";
// Шапка встраивается в бандл: fetch по file:// в WebView запрещён.
import hatJem from "../../assets/new-year/head-creeper.jem?raw";
import hatPng from "../../assets/new-year/head-creeper.png?inline";
const HAT_JEM = URL.createObjectURL(new Blob([hatJem], { type: "application/json" }));

type Frame = { fillY: number; maxFillX: number; offsetY: number };
const VIEW: Frame = { fillY: 0.58, maxFillX: 0.66, offsetY: 0.02 };
const SHOTS: Record<string, Frame> = {
  hero: { fillY: 0.56, maxFillX: 0.7, offsetY: -0.16 },
  bust: { fillY: 0.58, maxFillX: 0.62, offsetY: 0.04 },
  back: { fillY: 0.54, maxFillX: 0.72, offsetY: -0.16 },
  discord: { fillY: 0.6, maxFillX: 0.58, offsetY: 0.05 },
};
const bridge = (window as any).RiftSkin as { onReady?: () => void; onError?: (m: string) => void } | undefined;
const canvas = document.getElementById("c") as HTMLCanvasElement;
let shot: string | null = null;
let hatLoaded = false;
let engine: SkinViewEngine;
try {
  engine = new SkinViewEngine(canvas, {
    autoDetectModel: true, idleAnimation: true, enableControls: true,
    antialias: false, transparent: false, presentation: "full", autoResize: false,
  } as any);
  (engine as any).controls.enableZoom = false;
  engine.start();
} catch (e) {
  bridge?.onError?.(String(e));
  throw e;
}

function fit(): void {
  const w = window.innerWidth, h = window.innerHeight;
  if (w < 2 || h < 2) return;
  engine.setSize(w, h);
  engine.fitPlayerToFrame(shot ? SHOTS[shot] : VIEW);
}
function background(hex: number): void {
  const bg = (engine as any).threeScene.background;
  bg?.setHex?.(hex);
  (engine as any).renderer?.setClearColor?.(hex, 1);
}
window.addEventListener("resize", () => setTimeout(fit, 60));

(window as any).rift = {
  async skin(url: string) {
    try { await engine.setSkin(url); fit(); } catch (e) { bridge?.onError?.(String(e)); }
  },
  async cape(url: string | null) {
    try { await engine.setCape(url || null); } catch (e) { bridge?.onError?.(String(e)); }
  },
  anim(id: string) {
    shot = null;
    engine.clearShotPreset();
    engine.setAnimation(createSkinAnimation(id as any));
    fit();
  },
  shot(id: string) {
    shot = id;
    engine.applyShotPreset(id as any);
    fit();
  },
  background,
  /** Новогодняя 3D-шапка (как loadWinterHat + setWinterHat в клиенте). */
  winterHat(on: boolean) {
    try {
      if (on && !hatLoaded) { engine.loadWinterHat(HAT_JEM, hatPng); hatLoaded = true; }
      engine.setWinterHat(on);
    } catch (e) { bridge?.onError?.(String(e)); }
  },
};
background(0x2a2426);
fit();
bridge?.onReady?.();
