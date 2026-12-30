import { useEffect, useMemo, useRef, useState } from "react";
import { Check, Pipette, RotateCcw, SlidersHorizontal } from "lucide-react";
import {
  ACCENT_PRESETS,
  computeAccentTokens,
  DEFAULT_ACCENT_COLOR,
  findAccentPreset,
  getAccentDisplayLabel,
  hexToHsv,
  hexToRgb,
  hsvToHex,
  isValidHexColor,
  normalizeAccentColor,
  relativeLuminance,
  resolveAccentHex,
  type HsvColor,
} from "../lib/theme";

interface ThemePalettePickerProps {
  value: string;
  isDark: boolean;
  variant: "full" | "popover";
  onPreview?: (nextAccent: string) => void;
  onChange: (nextAccent: string) => void;
}

function swatchCheckColor(hex: string): string {
  return relativeLuminance(hexToRgb(hex)) > 0.42 ? "#121316" : "#ffffff";
}

export function ThemePalettePicker({
  value,
  isDark,
  variant,
  onPreview,
  onChange,
}: ThemePalettePickerProps) {
  const normalized = normalizeAccentColor(value);
  const activePreset = findAccentPreset(normalized);
  const isCustomActive = !activePreset;
  const resolvedHex = resolveAccentHex(normalized, isDark);

  const [hsv, setHsv] = useState<HsvColor>(() => hexToHsv(resolvedHex));
  const [hexInput, setHexInput] = useState<string>(resolvedHex.toUpperCase());
  const [hexInvalid, setHexInvalid] = useState(false);
  const [customExpanded, setCustomExpanded] = useState<boolean>(
    variant === "full" || isCustomActive
  );

  const padRef = useRef<HTMLDivElement>(null);
  const draggingPadRef = useRef(false);
  const latestHexRef = useRef(resolvedHex);

  useEffect(() => {
    const nextHex = resolveAccentHex(normalized, isDark);
    latestHexRef.current = nextHex;
    if (!draggingPadRef.current) {
      setHsv(hexToHsv(nextHex));
      setHexInput(nextHex.toUpperCase());
      setHexInvalid(false);
    }
    if (isCustomActive && variant === "popover") {
      setCustomExpanded(true);
    }
  }, [normalized, isDark, isCustomActive, variant]);

  const previewTokens = useMemo(
    () => computeAccentTokens(normalized, isDark),
    [normalized, isDark]
  );

  const emitPreview = (nextHex: string) => {
    const lower = nextHex.toLowerCase();
    latestHexRef.current = lower;
    setHexInput(lower.toUpperCase());
    setHexInvalid(false);
    if (onPreview) {
      onPreview(lower);
    } else {
      onChange(lower);
    }
  };

  const commitHex = (nextHex: string) => {
    const lower = nextHex.toLowerCase();
    latestHexRef.current = lower;
    setHexInput(lower.toUpperCase());
    setHexInvalid(false);
    onChange(lower);
  };

  const updatePadFromPointer = (clientX: number, clientY: number) => {
    const rect = padRef.current?.getBoundingClientRect();
    if (!rect || rect.width <= 0 || rect.height <= 0) return;
    const xRatio = Math.max(0, Math.min(1, (clientX - rect.left) / rect.width));
    const yRatio = Math.max(0, Math.min(1, (clientY - rect.top) / rect.height));
    const nextHsv: HsvColor = {
      h: hsv.h,
      s: xRatio * 100,
      v: (1 - yRatio) * 100,
    };
    setHsv(nextHsv);
    emitPreview(hsvToHex(nextHsv));
  };

  const handlePadPointerDown = (e: React.PointerEvent<HTMLDivElement>) => {
    e.preventDefault();
    draggingPadRef.current = true;
    e.currentTarget.setPointerCapture(e.pointerId);
    updatePadFromPointer(e.clientX, e.clientY);
  };

  const handlePadPointerMove = (e: React.PointerEvent<HTMLDivElement>) => {
    if (!draggingPadRef.current) return;
    updatePadFromPointer(e.clientX, e.clientY);
  };

  const handlePadPointerUp = (e: React.PointerEvent<HTMLDivElement>) => {
    if (!draggingPadRef.current) return;
    draggingPadRef.current = false;
    if (e.currentTarget.hasPointerCapture(e.pointerId)) {
      e.currentTarget.releasePointerCapture(e.pointerId);
    }
    commitHex(latestHexRef.current);
  };

  const handleHueChange = (nextHue: number) => {
    const nextHsv: HsvColor = {
      h: nextHue,
      s: hsv.s < 8 ? 55 : hsv.s,
      v: hsv.v < 15 ? 65 : hsv.v,
    };
    setHsv(nextHsv);
    emitPreview(hsvToHex(nextHsv));
  };

  const handleHexTextChange = (raw: string) => {
    const cleaned = raw.trim();
    setHexInput(raw.toUpperCase());
    const withHash = cleaned.startsWith("#") ? cleaned : `#${cleaned}`;
    if (isValidHexColor(withHash)) {
      const lower = withHash.toLowerCase();
      setHsv(hexToHsv(lower));
      setHexInvalid(false);
      commitHex(lower);
    } else {
      setHexInvalid(cleaned.length > 0);
    }
  };

  const handleHexBlur = () => {
    const cleaned = hexInput.trim();
    const withHash = cleaned.startsWith("#") ? cleaned : `#${cleaned}`;
    if (isValidHexColor(withHash)) {
      const lower = withHash.toLowerCase();
      setHexInput(lower.toUpperCase());
      setHexInvalid(false);
      if (lower !== normalized) {
        commitHex(lower);
      }
    } else {
      setHexInput(resolvedHex.toUpperCase());
      setHexInvalid(false);
    }
  };

  const handleReset = () => {
    onChange(DEFAULT_ACCENT_COLOR);
  };

  const isDefault = normalized === DEFAULT_ACCENT_COLOR;
  const pureHueHex = hsvToHex({ h: hsv.h, s: 100, v: 100 });
  const contrastLabel =
    previewTokens.contrastRatio >= 7
      ? `AAA ${previewTokens.contrastRatio.toFixed(1)}:1`
      : `AA ${previewTokens.contrastRatio.toFixed(1)}:1`;

  return (
    <div className={variant === "full" ? "space-y-3.5" : "space-y-3"}>
      {/* Header Row */}
      <div className="flex items-center justify-between gap-2">
        <div className="flex min-w-0 items-center gap-2">
          <span
            className="h-3 w-3 shrink-0 rounded-full ring-1 ring-black/10 dark:ring-white/15"
            style={{ backgroundColor: previewTokens.accent }}
          />
          <span className="truncate text-xs font-semibold text-[var(--text-primary)]">
            {variant === "full" ? "主题强调色" : "强调色"}
          </span>
          <span className="truncate text-[11px] text-[var(--text-muted)]">
            {getAccentDisplayLabel(normalized)}
          </span>
        </div>

        {!isDefault && (
          <button
            type="button"
            onClick={handleReset}
            className="inline-flex shrink-0 items-center gap-1 rounded-md px-1.5 py-0.5 text-[11px] font-medium text-[var(--text-muted)] transition-colors hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
          >
            <RotateCcw className="h-3 w-3" />
            <span>恢复默认</span>
          </button>
        )}
      </div>

      {/* 8 Curated Preset Swatches */}
      {variant === "full" ? (
        <div
          role="radiogroup"
          aria-label="预设主题色"
          className="grid grid-cols-4 gap-2"
        >
          {ACCENT_PRESETS.map((preset) => {
            const selected = normalized === preset.id;
            const swatchHex = isDark ? preset.darkHex : preset.lightHex;
            return (
              <button
                key={preset.id}
                type="button"
                role="radio"
                aria-checked={selected}
                onClick={() => onChange(preset.id)}
                title={`${preset.label} (${preset.lightHex})`}
                className={`group flex items-center gap-2 rounded-lg border px-2.5 py-2 text-left transition-colors ${
                  selected
                    ? "border-[var(--accent-border)] bg-[var(--accent-soft)] text-[var(--accent-soft-fg)]"
                    : "border-[var(--border-hairline)] bg-[var(--surface-elevated)] text-[var(--text-secondary)] hover:border-[var(--border-subtle)] hover:bg-[var(--surface-subtle)] hover:text-[var(--text-primary)]"
                }`}
              >
                <span
                  className={`flex h-5 w-5 shrink-0 items-center justify-center rounded-full transition-transform ${
                    selected
                      ? "scale-105 ring-2 ring-[var(--accent-ring)] ring-offset-1 ring-offset-[var(--surface-elevated)]"
                      : "ring-1 ring-black/10 group-hover:scale-105 dark:ring-white/15"
                  }`}
                  style={{ backgroundColor: swatchHex }}
                >
                  {selected && (
                    <Check
                      className="h-3 w-3 stroke-[2.5]"
                      style={{ color: swatchCheckColor(swatchHex) }}
                    />
                  )}
                </span>
                <span className="truncate text-[11.5px] font-medium">
                  {preset.label}
                </span>
              </button>
            );
          })}
        </div>
      ) : (
        <div
          role="radiogroup"
          aria-label="预设主题色"
          className="grid grid-cols-4 gap-2"
        >
          {ACCENT_PRESETS.map((preset) => {
            const selected = normalized === preset.id;
            const swatchHex = isDark ? preset.darkHex : preset.lightHex;
            return (
              <button
                key={preset.id}
                type="button"
                role="radio"
                aria-checked={selected}
                aria-label={preset.label}
                title={preset.label}
                onClick={() => onChange(preset.id)}
                className="group flex flex-col items-center gap-1 rounded-lg py-1 transition-colors hover:bg-[var(--surface-hover)]"
              >
                <span
                  className={`flex h-6 w-6 items-center justify-center rounded-full transition-transform ${
                    selected
                      ? "scale-105 ring-2 ring-[var(--accent)] ring-offset-2 ring-offset-[var(--surface-elevated)]"
                      : "ring-1 ring-black/10 group-hover:scale-105 dark:ring-white/15"
                  }`}
                  style={{ backgroundColor: swatchHex }}
                >
                  {selected && (
                    <Check
                      className="h-3 w-3 stroke-[2.5]"
                      style={{ color: swatchCheckColor(swatchHex) }}
                    />
                  )}
                </span>
                <span
                  className={`max-w-full truncate text-[10px] leading-none ${
                    selected
                      ? "font-medium text-[var(--text-primary)]"
                      : "text-[var(--text-muted)]"
                  }`}
                >
                  {preset.label}
                </span>
              </button>
            );
          })}
        </div>
      )}

      {/* Custom Palette Toggle (Popover) or Section (Full) */}
      <div className="border-t border-[var(--border-hairline)] pt-2.5">
        {variant === "popover" && (
          <button
            type="button"
            onClick={() => setCustomExpanded((prev) => !prev)}
            className="flex w-full items-center justify-between rounded-md py-1 text-[11.5px] font-medium text-[var(--text-secondary)] transition-colors hover:text-[var(--text-primary)]"
          >
            <span className="inline-flex items-center gap-1.5">
              <SlidersHorizontal className="h-3.5 w-3.5 text-[var(--text-muted)]" />
              <span>自定义调色盘</span>
            </span>
            <span className="font-mono text-[10.5px] text-[var(--text-muted)]">
              {customExpanded ? "收起" : resolvedHex.toUpperCase()}
            </span>
          </button>
        )}

        {(variant === "full" || customExpanded) && (
          <div className={variant === "popover" ? "mt-2 space-y-2.5" : "space-y-3"}>
            {variant === "full" && (
              <div className="flex items-center justify-between">
                <span className="text-[11.5px] font-medium text-[var(--text-secondary)]">
                  自定义调色盘
                </span>
                <span className="text-[10.5px] text-[var(--text-muted)]">
                  拖动色板或输入 HEX，自动匹配浅/深色对比度
                </span>
              </div>
            )}

            {/* 2D Saturation / Brightness Pad */}
            <div
              ref={padRef}
              onPointerDown={handlePadPointerDown}
              onPointerMove={handlePadPointerMove}
              onPointerUp={handlePadPointerUp}
              role="slider"
              aria-label="自定义颜色饱和度与明度"
              aria-valuetext={resolvedHex.toUpperCase()}
              tabIndex={0}
              className={`relative w-full cursor-crosshair touch-none overflow-hidden rounded-lg border border-[var(--border-subtle)] select-none ${
                variant === "full" ? "h-28" : "h-24"
              }`}
              style={{
                backgroundColor: pureHueHex,
                backgroundImage:
                  "linear-gradient(to top, #000000, transparent), linear-gradient(to right, #ffffff, transparent)",
              }}
            >
              <span
                className="pointer-events-none absolute h-3.5 w-3.5 -translate-x-1/2 -translate-y-1/2 rounded-full border-2 border-white shadow-[0_1px_4px_rgba(0,0,0,0.45)]"
                style={{
                  left: `${hsv.s}%`,
                  top: `${100 - hsv.v}%`,
                  backgroundColor: hsvToHex(hsv),
                }}
              />
            </div>

            {/* Hue Slider */}
            <div className="flex items-center gap-2.5">
              <input
                type="range"
                min={0}
                max={360}
                step={1}
                value={Math.round(hsv.h)}
                aria-label="色相"
                onChange={(e) => handleHueChange(Number(e.target.value))}
                onPointerUp={() => commitHex(latestHexRef.current)}
                onKeyUp={() => commitHex(latestHexRef.current)}
                className="hue-slider flex-1"
              />
              <span className="w-8 text-right font-mono text-[10.5px] tabular-nums text-[var(--text-muted)]">
                {Math.round(hsv.h)}°
              </span>
            </div>

            {/* Native Picker + Hex Input + Contrast Preview Pill */}
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="flex items-center gap-1.5">
                <label
                  title="打开系统取色器"
                  className="relative inline-flex h-7.5 w-7.5 shrink-0 cursor-pointer items-center justify-center overflow-hidden rounded-md border border-[var(--border-subtle)] transition-transform hover:scale-105"
                  style={{ backgroundColor: resolvedHex }}
                >
                  <Pipette
                    className="h-3.5 w-3.5 opacity-90"
                    style={{ color: swatchCheckColor(resolvedHex) }}
                  />
                  <input
                    type="color"
                    value={resolvedHex}
                    onChange={(e) => {
                      const next = e.target.value.toLowerCase();
                      setHsv(hexToHsv(next));
                      commitHex(next);
                    }}
                    aria-label="系统取色器"
                    className="absolute inset-0 cursor-pointer opacity-0"
                  />
                </label>

                <input
                  type="text"
                  value={hexInput}
                  onChange={(e) => handleHexTextChange(e.target.value)}
                  onBlur={handleHexBlur}
                  onKeyDown={(e) => {
                    if (e.key === "Enter") {
                      e.preventDefault();
                      handleHexBlur();
                    }
                  }}
                  maxLength={7}
                  spellCheck={false}
                  aria-label="十六进制色值"
                  placeholder="#225CC7"
                  className={`input-surface h-7.5 w-[88px] rounded-md px-2 font-mono text-[11.5px] uppercase ${
                    hexInvalid ? "border-red-500/70" : ""
                  }`}
                />
              </div>

              {/* Live Contrast Preview Pill */}
              <div className="flex items-center gap-1.5">
                <span
                  className="inline-flex h-6 items-center rounded-md px-2 text-[10.5px] font-medium"
                  style={{
                    backgroundColor: previewTokens.accent,
                    color: previewTokens.accentFg,
                  }}
                >
                  按钮预览
                </span>
                <span
                  className="inline-flex h-6 items-center rounded-md border px-1.5 font-mono text-[10px] font-medium tabular-nums"
                  style={{
                    backgroundColor: previewTokens.accentSoft,
                    borderColor: previewTokens.accentBorder,
                    color: previewTokens.accentSoftFg,
                  }}
                >
                  {contrastLabel}
                </span>
              </div>
            </div>
          </div>
        )}
      </div>
    </div>
  );
}
