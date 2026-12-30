import type { ThemeMode } from "../types";

export type AccentPresetId =
  | "graphite"
  | "ocean"
  | "sage"
  | "amber"
  | "terracotta"
  | "indigo"
  | "plum"
  | "slate";

export interface AccentPreset {
  id: AccentPresetId;
  label: string;
  lightHex: string;
  darkHex: string;
}

export const DEFAULT_ACCENT_COLOR: AccentPresetId = "graphite";

export const ACCENT_PRESETS: readonly AccentPreset[] = [
  {
    id: "graphite",
    label: "石墨墨岩",
    lightHex: "#3f444d",
    darkHex: "#c8cdd6",
  },
  {
    id: "ocean",
    label: "海湾蓝",
    lightHex: "#225cc7",
    darkHex: "#6998f2",
  },
  {
    id: "sage",
    label: "鼠尾草绿",
    lightHex: "#2e6f5b",
    darkHex: "#5bb397",
  },
  {
    id: "amber",
    label: "琥珀茶",
    lightHex: "#a16207",
    darkHex: "#dfa248",
  },
  {
    id: "terracotta",
    label: "陶土赤",
    lightHex: "#b84a39",
    darkHex: "#e07b6b",
  },
  {
    id: "indigo",
    label: "靛青",
    lightHex: "#4448a8",
    darkHex: "#878be8",
  },
  {
    id: "plum",
    label: "烟梅",
    lightHex: "#7d4a6d",
    darkHex: "#c286b0",
  },
  {
    id: "slate",
    label: "雾蓝灰",
    lightHex: "#4a657c",
    darkHex: "#82a3bf",
  },
] as const;

export const THEME_CACHE_KEY = "maildock:theme-cache-v1";

export interface RgbColor {
  r: number;
  g: number;
  b: number;
}

export interface HslColor {
  h: number; // 0..360
  s: number; // 0..100
  l: number; // 0..100
}

export interface HsvColor {
  h: number; // 0..360
  s: number; // 0..100
  v: number; // 0..100
}

export interface AccentCssTokens {
  accent: string;
  accentHover: string;
  accentFg: string;
  accentSoft: string;
  accentSoftHover: string;
  accentSoftFg: string;
  accentBorder: string;
  accentRing: string;
  contrastRatio: number;
}

const LIGHT_SURFACE_RGB: RgbColor = { r: 255, g: 255, b: 255 };
const DARK_SURFACE_RGB: RgbColor = { r: 23, g: 24, b: 28 };
const WHITE_RGB: RgbColor = { r: 255, g: 255, b: 255 };
const NEAR_BLACK_RGB: RgbColor = { r: 18, g: 19, b: 22 };

function clampNum(val: number, min: number, max: number): number {
  return Math.max(min, Math.min(max, val));
}

export function isValidHexColor(raw: string): boolean {
  return /^#[0-9a-f]{6}$/i.test(raw.trim());
}

export function findAccentPreset(raw: string): AccentPreset | null {
  const key = raw.trim().toLowerCase();
  return ACCENT_PRESETS.find((preset) => preset.id === key) ?? null;
}

export function normalizeAccentColor(raw: string | null | undefined): string {
  const trimmed = (raw ?? "").trim().toLowerCase();
  if (!trimmed) return DEFAULT_ACCENT_COLOR;
  const preset = findAccentPreset(trimmed);
  if (preset) return preset.id;
  if (isValidHexColor(trimmed)) return trimmed;
  return DEFAULT_ACCENT_COLOR;
}

export function resolveAccentHex(
  accentColor: string,
  isDark: boolean
): string {
  const normalized = normalizeAccentColor(accentColor);
  const preset = findAccentPreset(normalized);
  if (preset) {
    return isDark ? preset.darkHex : preset.lightHex;
  }
  return normalized;
}

export function getAccentDisplayLabel(accentColor: string): string {
  const normalized = normalizeAccentColor(accentColor);
  const preset = findAccentPreset(normalized);
  if (preset) return preset.label;
  return `自定义 ${normalized.toUpperCase()}`;
}

export function hexToRgb(hex: string): RgbColor {
  const clean = hex.replace(/^#/, "");
  if (clean.length !== 6) {
    return { r: 63, g: 68, b: 77 };
  }
  const num = Number.parseInt(clean, 16);
  if (!Number.isFinite(num)) {
    return { r: 63, g: 68, b: 77 };
  }
  return {
    r: (num >> 16) & 255,
    g: (num >> 8) & 255,
    b: num & 255,
  };
}

export function rgbToHex({ r, g, b }: RgbColor): string {
  const toHex = (n: number) =>
    clampNum(Math.round(n), 0, 255).toString(16).padStart(2, "0");
  return `#${toHex(r)}${toHex(g)}${toHex(b)}`;
}

export function rgbToHsl({ r, g, b }: RgbColor): HslColor {
  const rn = r / 255;
  const gn = g / 255;
  const bn = b / 255;
  const max = Math.max(rn, gn, bn);
  const min = Math.min(rn, gn, bn);
  const l = (max + min) / 2;
  const d = max - min;

  if (d === 0) {
    return { h: 0, s: 0, l: l * 100 };
  }

  const s = l > 0.5 ? d / (2 - max - min) : d / (max + min);
  let h = 0;
  if (max === rn) {
    h = (gn - bn) / d + (gn < bn ? 6 : 0);
  } else if (max === gn) {
    h = (bn - rn) / d + 2;
  } else {
    h = (rn - gn) / d + 4;
  }

  return {
    h: (h / 6) * 360,
    s: s * 100,
    l: l * 100,
  };
}

export function hslToRgb({ h, s, l }: HslColor): RgbColor {
  const hn = (((h % 360) + 360) % 360) / 360;
  const sn = clampNum(s, 0, 100) / 100;
  const ln = clampNum(l, 0, 100) / 100;

  if (sn === 0) {
    const gray = Math.round(ln * 255);
    return { r: gray, g: gray, b: gray };
  }

  const q = ln < 0.5 ? ln * (1 + sn) : ln + sn - ln * sn;
  const p = 2 * ln - q;

  const hue2rgb = (t: number) => {
    let tt = t;
    if (tt < 0) tt += 1;
    if (tt > 1) tt -= 1;
    if (tt < 1 / 6) return p + (q - p) * 6 * tt;
    if (tt < 1 / 2) return q;
    if (tt < 2 / 3) return p + (q - p) * (2 / 3 - tt) * 6;
    return p;
  };

  return {
    r: Math.round(hue2rgb(hn + 1 / 3) * 255),
    g: Math.round(hue2rgb(hn) * 255),
    b: Math.round(hue2rgb(hn - 1 / 3) * 255),
  };
}

export function rgbToHsv({ r, g, b }: RgbColor): HsvColor {
  const rn = r / 255;
  const gn = g / 255;
  const bn = b / 255;
  const max = Math.max(rn, gn, bn);
  const min = Math.min(rn, gn, bn);
  const d = max - min;

  let h = 0;
  if (d !== 0) {
    if (max === rn) {
      h = ((gn - bn) / d) % 6;
    } else if (max === gn) {
      h = (bn - rn) / d + 2;
    } else {
      h = (rn - gn) / d + 4;
    }
    h *= 60;
    if (h < 0) h += 360;
  }

  const s = max === 0 ? 0 : (d / max) * 100;
  const v = max * 100;
  return { h, s, v };
}

export function hsvToRgb({ h, s, v }: HsvColor): RgbColor {
  const hn = ((h % 360) + 360) % 360;
  const sn = clampNum(s, 0, 100) / 100;
  const vn = clampNum(v, 0, 100) / 100;

  const c = vn * sn;
  const x = c * (1 - Math.abs(((hn / 60) % 2) - 1));
  const m = vn - c;

  let r1 = 0;
  let g1 = 0;
  let b1 = 0;

  if (hn < 60) {
    r1 = c;
    g1 = x;
  } else if (hn < 120) {
    r1 = x;
    g1 = c;
  } else if (hn < 180) {
    g1 = c;
    b1 = x;
  } else if (hn < 240) {
    g1 = x;
    b1 = c;
  } else if (hn < 300) {
    r1 = x;
    b1 = c;
  } else {
    r1 = c;
    b1 = x;
  }

  return {
    r: Math.round((r1 + m) * 255),
    g: Math.round((g1 + m) * 255),
    b: Math.round((b1 + m) * 255),
  };
}

export function hexToHsv(hex: string): HsvColor {
  return rgbToHsv(hexToRgb(hex));
}

export function hsvToHex(hsv: HsvColor): string {
  return rgbToHex(hsvToRgb(hsv));
}

export function relativeLuminance({ r, g, b }: RgbColor): number {
  const toLinear = (channel: number) => {
    const c = channel / 255;
    return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
  };
  return (
    0.2126 * toLinear(r) + 0.7152 * toLinear(g) + 0.0722 * toLinear(b)
  );
}

export function contrastRatio(a: RgbColor, b: RgbColor): number {
  const l1 = relativeLuminance(a);
  const l2 = relativeLuminance(b);
  const lighter = Math.max(l1, l2);
  const darker = Math.min(l1, l2);
  return (lighter + 0.05) / (darker + 0.05);
}

function rgba(rgb: RgbColor, alpha: number): string {
  return `rgba(${rgb.r}, ${rgb.g}, ${rgb.b}, ${alpha})`;
}

/**
 * Adjusts HSL lightness smoothly until the foreground (white or near-black)
 * reaches at least `targetRatio` contrast against the accent background.
 */
function ensureAccessibleAccentFill(
  baseRgb: RgbColor,
  isDark: boolean,
  isCustomHex: boolean
): { rgb: RgbColor; fgHex: string; ratio: number } {
  const hsl = rgbToHsl(baseRgb);

  // In dark mode, lift dark custom colors (e.g. #112233) so they stay clearly legible on charcoal
  if (isDark && isCustomHex) {
    if (hsl.l < 58) {
      hsl.l = clampNum(58 + (hsl.l / 58) * 14, 58, 72);
    }
    if (hsl.s > 72 && hsl.l > 55) {
      hsl.s = Math.min(hsl.s, 76);
    }
  } else if (!isDark && isCustomHex) {
    // In light mode, prevent ultra-bright custom colors from washing out on white paper
    if (hsl.l > 56) {
      hsl.l = clampNum(46 + ((hsl.l - 56) / 44) * 8, 44, 54);
    }
  }

  let candidate = hslToRgb(hsl);
  let whiteRatio = contrastRatio(candidate, WHITE_RGB);
  let darkRatio = contrastRatio(candidate, NEAR_BLACK_RGB);

  // Pick foreground with higher contrast; if below 4.5, nudge lightness gently
  const preferDarkText = isDark
    ? darkRatio >= whiteRatio
    : darkRatio > whiteRatio && hsl.l >= 60;
  const fgRgb = preferDarkText ? NEAR_BLACK_RGB : WHITE_RGB;

  for (let step = 0; step < 30; step += 1) {
    const currentRatio = contrastRatio(candidate, fgRgb);
    if (currentRatio >= 4.5) {
      return {
        rgb: candidate,
        fgHex: preferDarkText ? "#121316" : "#ffffff",
        ratio: currentRatio,
      };
    }
    hsl.l = preferDarkText
      ? clampNum(hsl.l + 2, 0, 92)
      : clampNum(hsl.l - 2, 12, 100);
    candidate = hslToRgb(hsl);
  }

  whiteRatio = contrastRatio(candidate, WHITE_RGB);
  darkRatio = contrastRatio(candidate, NEAR_BLACK_RGB);
  const useDark = darkRatio >= whiteRatio;
  return {
    rgb: candidate,
    fgHex: useDark ? "#121316" : "#ffffff",
    ratio: Math.max(whiteRatio, darkRatio),
  };
}

/**
 * Ensures accent text on tonal/canvas surfaces maintains >= 4.5:1 readability.
 */
function ensureAccessibleSoftFg(baseRgb: RgbColor, isDark: boolean): RgbColor {
  const hsl = rgbToHsl(baseRgb);
  const surface = isDark ? DARK_SURFACE_RGB : LIGHT_SURFACE_RGB;

  let candidate = hslToRgb(hsl);
  for (let step = 0; step < 36; step += 1) {
    if (contrastRatio(candidate, surface) >= 4.6) {
      return candidate;
    }
    hsl.l = isDark
      ? clampNum(hsl.l + 2.5, 0, 92)
      : clampNum(hsl.l - 2.5, 14, 100);
    candidate = hslToRgb(hsl);
  }
  return candidate;
}

export function computeAccentTokens(
  accentColor: string,
  isDark: boolean
): AccentCssTokens {
  const normalized = normalizeAccentColor(accentColor);
  const preset = findAccentPreset(normalized);
  const isCustomHex = !preset;
  const sourceHex = preset
    ? isDark
      ? preset.darkHex
      : preset.lightHex
    : normalized;
  const sourceRgb = hexToRgb(sourceHex);

  const { rgb: fillRgb, fgHex, ratio } = ensureAccessibleAccentFill(
    sourceRgb,
    isDark,
    isCustomHex
  );

  const fillHsl = rgbToHsl(fillRgb);
  const hoverHsl: HslColor = {
    h: fillHsl.h,
    s: fillHsl.s,
    l: isDark
      ? clampNum(fillHsl.l + (fillHsl.l > 70 ? -6 : 6), 18, 92)
      : clampNum(fillHsl.l - 6, 12, 85),
  };
  const hoverRgb = hslToRgb(hoverHsl);

  const softFgRgb = ensureAccessibleSoftFg(fillRgb, isDark);

  const isGraphite = preset?.id === "graphite";

  return {
    accent: rgbToHex(fillRgb),
    accentHover: rgbToHex(hoverRgb),
    accentFg: fgHex,
    accentSoft: rgba(
      fillRgb,
      isDark ? (isGraphite ? 0.14 : 0.16) : isGraphite ? 0.09 : 0.1
    ),
    accentSoftHover: rgba(
      fillRgb,
      isDark ? (isGraphite ? 0.2 : 0.23) : isGraphite ? 0.14 : 0.15
    ),
    accentSoftFg: rgbToHex(softFgRgb),
    accentBorder: rgba(
      fillRgb,
      isDark ? (isGraphite ? 0.26 : 0.34) : isGraphite ? 0.22 : 0.26
    ),
    accentRing: rgba(fillRgb, isDark ? 0.42 : 0.32),
    contrastRatio: ratio,
  };
}

export function resolveIsDarkTheme(themeMode: ThemeMode): boolean {
  if (themeMode === "dark") return true;
  if (themeMode === "light") return false;
  if (typeof window === "undefined" || !window.matchMedia) return false;
  return window.matchMedia("(prefers-color-scheme: dark)").matches;
}

function tokensToVarMap(tokens: AccentCssTokens): Record<string, string> {
  return {
    "--accent": tokens.accent,
    "--accent-hover": tokens.accentHover,
    "--accent-fg": tokens.accentFg,
    "--accent-soft": tokens.accentSoft,
    "--accent-soft-hover": tokens.accentSoftHover,
    "--accent-soft-fg": tokens.accentSoftFg,
    "--accent-border": tokens.accentBorder,
    "--accent-ring": tokens.accentRing,
  };
}

interface CachedThemeState {
  theme: ThemeMode;
  accentColor: string;
  lightVars: Record<string, string>;
  darkVars: Record<string, string>;
}

export function applyThemeAndAccent(
  themeMode: ThemeMode,
  accentColor: string,
  persistCache = true
): { isDark: boolean; tokens: AccentCssTokens } {
  const normalizedAccent = normalizeAccentColor(accentColor);
  const isDark = resolveIsDarkTheme(themeMode);
  const tokens = computeAccentTokens(normalizedAccent, isDark);

  if (typeof document !== "undefined") {
    const root = document.documentElement;
    root.classList.toggle("dark", isDark);
    const varMap = tokensToVarMap(tokens);
    for (const [key, value] of Object.entries(varMap)) {
      root.style.setProperty(key, value);
    }
  }

  if (persistCache && typeof window !== "undefined") {
    try {
      const lightVars = tokensToVarMap(
        computeAccentTokens(normalizedAccent, false)
      );
      const darkVars = tokensToVarMap(
        computeAccentTokens(normalizedAccent, true)
      );
      const payload: CachedThemeState = {
        theme: themeMode,
        accentColor: normalizedAccent,
        lightVars,
        darkVars,
      };
      window.localStorage.setItem(THEME_CACHE_KEY, JSON.stringify(payload));
    } catch {
      // Ignore storage write errors
    }
  }

  return { isDark, tokens };
}

export function readCachedThemePreference(): {
  theme: ThemeMode;
  accentColor: string;
} {
  if (typeof window === "undefined") {
    return { theme: "system", accentColor: DEFAULT_ACCENT_COLOR };
  }
  try {
    const raw = window.localStorage.getItem(THEME_CACHE_KEY);
    if (!raw) {
      return { theme: "system", accentColor: DEFAULT_ACCENT_COLOR };
    }
    const parsed = JSON.parse(raw) as Partial<CachedThemeState>;
    const theme: ThemeMode =
      parsed.theme === "light" ||
      parsed.theme === "dark" ||
      parsed.theme === "system"
        ? parsed.theme
        : "system";
    const accentColor = normalizeAccentColor(parsed.accentColor);
    return { theme, accentColor };
  } catch {
    return { theme: "system", accentColor: DEFAULT_ACCENT_COLOR };
  }
}

export function hydrateThemeFromCache(): {
  theme: ThemeMode;
  accentColor: string;
  isDark: boolean;
} {
  const cached = readCachedThemePreference();
  const { isDark } = applyThemeAndAccent(
    cached.theme,
    cached.accentColor,
    false
  );
  return { ...cached, isDark };
}
