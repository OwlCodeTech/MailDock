import { useEffect, useRef, useState } from "react";
import QRCode from "qrcode";
import {
  AlertCircle,
  Check,
  CheckCircle2,
  ChevronLeft,
  ChevronRight,
  Copy,
  Download,
  Eye,
  EyeOff,
  FileUp,
  Loader2,
  Pause,
  Play,
  QrCode,
  ShieldCheck,
  Sparkles,
  Upload,
} from "lucide-react";
import {
  copyToClipboard,
  exportEncryptedConfig,
  formatError,
  importEncryptedConfig,
} from "../lib/tauri";
import type {
  AccountSummary,
  ExportConfigOutput,
  ImportReport,
} from "../types";

interface TransferPanelProps {
  accounts: AccountSummary[];
  onDataImported: () => Promise<void>;
}

type TransferMode = "export" | "import";

const PASSPHRASE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

function generateRandomPassphrase(): string {
  const bytes = new Uint8Array(12);
  if (typeof crypto !== "undefined" && crypto.getRandomValues) {
    crypto.getRandomValues(bytes);
  } else {
    for (let i = 0; i < bytes.length; i++) {
      bytes[i] = Math.floor(Math.random() * 256);
    }
  }
  const chars = Array.from(
    bytes,
    (b) => PASSPHRASE_ALPHABET[b % PASSPHRASE_ALPHABET.length]
  );
  return `${chars.slice(0, 4).join("")}-${chars.slice(4, 8).join("")}-${chars.slice(8, 12).join("")}`;
}

function formatDateStamp(): string {
  const d = new Date();
  const yyyy = d.getFullYear();
  const mm = String(d.getMonth() + 1).padStart(2, "0");
  const dd = String(d.getDate()).padStart(2, "0");
  return `${yyyy}${mm}${dd}`;
}

export function TransferPanel({
  accounts,
  onDataImported,
}: TransferPanelProps) {
  const [mode, setMode] = useState<TransferMode>("export");

  // Export state
  const [selectedIds, setSelectedIds] = useState<string[]>(() =>
    accounts.map((a) => a.id)
  );
  const [includeProxy, setIncludeProxy] = useState(true);
  const [includePushPairing, setIncludePushPairing] = useState(true);
  const [exportPassphrase, setExportPassphrase] = useState("");
  const [showExportPass, setShowExportPass] = useState(true);
  const [copiedPass, setCopiedPass] = useState(false);
  const [exporting, setExporting] = useState(false);
  const [exportError, setExportError] = useState<string | null>(null);
  const [exportOutput, setExportOutput] = useState<ExportConfigOutput | null>(
    null
  );

  // QR carousel state
  const [chunkIndex, setChunkIndex] = useState(0);
  const [autoPlay, setAutoPlay] = useState(true);
  const [qrDataUrl, setQrDataUrl] = useState<string | null>(null);
  const [qrRenderError, setQrRenderError] = useState<string | null>(null);

  // Import state
  const fileInputRef = useRef<HTMLInputElement>(null);
  const [importFileName, setImportFileName] = useState<string | null>(null);
  const [sealedJsonText, setSealedJsonText] = useState("");
  const [importPassphrase, setImportPassphrase] = useState("");
  const [showImportPass, setShowImportPass] = useState(false);
  const [updateExisting, setUpdateExisting] = useState(true);
  const [importing, setImporting] = useState(false);
  const [importError, setImportError] = useState<string | null>(null);
  const [importReport, setImportReport] = useState<ImportReport | null>(null);

  // Keep selectedIds synced with available accounts when list changes
  useEffect(() => {
    setSelectedIds((prev) => {
      const validIds = new Set(accounts.map((a) => a.id));
      const kept = prev.filter((id) => validIds.has(id));
      if (kept.length === 0 && accounts.length > 0 && prev.length === 0) {
        return accounts.map((a) => a.id);
      }
      return kept;
    });
  }, [accounts]);

  // Render active QR chunk offline via qrcode
  const totalChunks = exportOutput?.qrChunks.length ?? 0;
  const activeChunk =
    exportOutput && totalChunks > 0
      ? exportOutput.qrChunks[Math.min(chunkIndex, totalChunks - 1)]
      : null;

  useEffect(() => {
    if (!activeChunk) {
      setQrDataUrl(null);
      setQrRenderError(null);
      return;
    }
    let cancelled = false;
    setQrRenderError(null);
    QRCode.toDataURL(activeChunk, {
      errorCorrectionLevel: "M",
      margin: 3,
      width: 268,
      color: {
        dark: "#09090b",
        light: "#ffffff",
      },
    })
      .then((url) => {
        if (!cancelled) {
          setQrDataUrl(url);
        }
      })
      .catch((err) => {
        if (!cancelled) {
          setQrRenderError(formatError(err));
        }
      });
    return () => {
      cancelled = true;
    };
  }, [activeChunk]);

  // Auto-play multi-chunk QR carousel every 1.6s
  useEffect(() => {
    if (!exportOutput || totalChunks <= 1 || !autoPlay) return;
    const timer = window.setInterval(() => {
      setChunkIndex((prev) => (prev + 1) % totalChunks);
    }, 1600);
    return () => window.clearInterval(timer);
  }, [exportOutput, totalChunks, autoPlay]);

  const allSelected =
    accounts.length > 0 && selectedIds.length === accounts.length;
  const selectedVaultCount = accounts
    .filter((a) => selectedIds.includes(a.id))
    .reduce((sum, a) => sum + a.vaultEntryCount, 0);

  const toggleAccount = (id: string) => {
    setSelectedIds((prev) =>
      prev.includes(id) ? prev.filter((item) => item !== id) : [...prev, id]
    );
  };

  const toggleAllAccounts = () => {
    if (allSelected) {
      setSelectedIds([]);
    } else {
      setSelectedIds(accounts.map((a) => a.id));
    }
  };

  const handleGeneratePassphrase = () => {
    const next = generateRandomPassphrase();
    setExportPassphrase(next);
    setShowExportPass(true);
    setExportError(null);
  };

  const handleCopyPassphrase = async () => {
    if (!exportPassphrase) return;
    try {
      await copyToClipboard(exportPassphrase);
      setCopiedPass(true);
      window.setTimeout(() => setCopiedPass(false), 1800);
    } catch (err) {
      setExportError(formatError(err));
    }
  };

  const handleExport = async () => {
    setExportError(null);
    if (
      selectedIds.length === 0 &&
      !includeProxy &&
      !includePushPairing
    ) {
      setExportError("请至少选择一个邮箱账号，或勾选代理/推送配对配置。");
      return;
    }
    if (Array.from(exportPassphrase).length < 6) {
      setExportError("请设置至少 6 位临时加密口令（可点击右侧随机生成）。");
      return;
    }

    setExporting(true);
    try {
      const output = await exportEncryptedConfig({
        accountIds: selectedIds,
        includeProxy,
        includePushPairing,
        passphrase: exportPassphrase,
      });
      setExportOutput(output);
      setChunkIndex(0);
      setAutoPlay(output.qrChunks.length > 1);
    } catch (err) {
      setExportError(formatError(err));
    } finally {
      setExporting(false);
    }
  };

  const handleDownloadMdock = () => {
    if (!exportOutput) return;
    const blob = new Blob([exportOutput.sealedJson], {
      type: "application/json;charset=utf-8",
    });
    const url = URL.createObjectURL(blob);
    const link = document.createElement("a");
    link.href = url;
    link.download = `maildock-backup-${formatDateStamp()}.mdock`;
    document.body.appendChild(link);
    link.click();
    link.remove();
    window.setTimeout(() => URL.revokeObjectURL(url), 1000);
  };

  const handleFileChange = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (!file) return;
    setImportError(null);
    setImportReport(null);
    try {
      const text = await file.text();
      setImportFileName(file.name);
      setSealedJsonText(text);
    } catch (err) {
      setImportError(`读取文件失败：${formatError(err)}`);
    } finally {
      e.target.value = "";
    }
  };

  const handleImport = async () => {
    setImportError(null);
    setImportReport(null);
    const trimmedJson = sealedJsonText.trim();
    if (!trimmedJson) {
      setImportError("请先选择 .mdock 加密备份文件或粘贴加密 JSON 内容。");
      return;
    }
    if (Array.from(importPassphrase).length < 6) {
      setImportError("请输入至少 6 位的解密口令。");
      return;
    }

    setImporting(true);
    try {
      const report = await importEncryptedConfig(
        trimmedJson,
        importPassphrase,
        updateExisting
      );
      setImportReport(report);
      await onDataImported();
    } catch (err) {
      setImportError(formatError(err));
    } finally {
      setImporting(false);
    }
  };

  return (
    <div className="space-y-4">
      {/* Sub-mode Switcher */}
      <div className="grid grid-cols-2 gap-1 rounded-xl bg-zinc-100 p-1 dark:bg-zinc-950">
        <button
          type="button"
          onClick={() => setMode("export")}
          className={`flex items-center justify-center gap-1.5 rounded-lg py-2 text-xs font-medium transition-colors ${
            mode === "export"
              ? "bg-white text-zinc-950 shadow-2xs dark:bg-zinc-800 dark:text-zinc-50"
              : "text-zinc-500 hover:text-zinc-800 dark:text-zinc-400 dark:hover:text-zinc-200"
          }`}
        >
          <QrCode className="h-3.5 w-3.5" />
          <span>导出到手机（二维码 / 文件）</span>
        </button>
        <button
          type="button"
          onClick={() => setMode("import")}
          className={`flex items-center justify-center gap-1.5 rounded-lg py-2 text-xs font-medium transition-colors ${
            mode === "import"
              ? "bg-white text-zinc-950 shadow-2xs dark:bg-zinc-800 dark:text-zinc-50"
              : "text-zinc-500 hover:text-zinc-800 dark:text-zinc-400 dark:hover:text-zinc-200"
          }`}
        >
          <Upload className="h-3.5 w-3.5" />
          <span>从 .mdock 文件导入</span>
        </button>
      </div>

      {mode === "export" ? (
        <div className="space-y-4">
          {/* Account Selection List */}
          <div className="rounded-xl border border-zinc-200/80 bg-zinc-50/50 p-3 dark:border-zinc-800 dark:bg-zinc-950/40">
            <div className="mb-2 flex items-center justify-between">
              <span className="text-xs font-semibold text-zinc-800 dark:text-zinc-200">
                选择要导出的邮箱（{selectedIds.length} / {accounts.length}）
              </span>
              {accounts.length > 0 && (
                <button
                  type="button"
                  onClick={toggleAllAccounts}
                  className="text-[11px] font-medium text-zinc-600 hover:text-zinc-900 dark:text-zinc-400 dark:hover:text-zinc-100"
                >
                  {allSelected ? "取消全选" : "全选"}
                </button>
              )}
            </div>

            {accounts.length === 0 ? (
              <p className="py-2 text-xs text-zinc-400 dark:text-zinc-500">
                当前暂无已添加的邮箱，仍可导出代理或协同推送配对配置。
              </p>
            ) : (
              <div className="max-h-36 space-y-1 overflow-y-auto pr-1">
                {accounts.map((acc) => {
                  const checked = selectedIds.includes(acc.id);
                  return (
                    <label
                      key={acc.id}
                      className="flex cursor-pointer items-center gap-2.5 rounded-lg px-2 py-1.5 text-xs transition-colors hover:bg-zinc-200/50 dark:hover:bg-zinc-800/60"
                    >
                      <input
                        type="checkbox"
                        checked={checked}
                        onChange={() => toggleAccount(acc.id)}
                        className="h-3.5 w-3.5 rounded accent-zinc-900 dark:accent-zinc-100"
                      />
                      <span
                        className="h-2 w-2 shrink-0 rounded-full"
                        style={{ backgroundColor: acc.color }}
                      />
                      <span className="truncate font-medium text-zinc-800 dark:text-zinc-200">
                        {acc.label}
                      </span>
                      {acc.vaultEntryCount > 0 && (
                        <span className="shrink-0 rounded bg-blue-500/10 px-1.5 py-0.25 text-[10px] font-medium text-blue-700 dark:bg-blue-500/20 dark:text-blue-300">
                          {acc.vaultEntryCount} 条账密/记事
                        </span>
                      )}
                      <span className="ml-auto truncate font-mono text-[11px] text-zinc-400 dark:text-zinc-500">
                        {acc.email}
                      </span>
                    </label>
                  );
                })}
              </div>
            )}

            {/* Additional options */}
            <div className="mt-2.5 space-y-2 border-t border-zinc-200/70 pt-2.5 dark:border-zinc-800/70">
              <div className="flex flex-wrap gap-x-5 gap-y-2">
                <label className="inline-flex cursor-pointer items-center gap-2 text-xs text-zinc-700 dark:text-zinc-300">
                  <input
                    type="checkbox"
                    checked={includeProxy}
                    onChange={(e) => setIncludeProxy(e.target.checked)}
                    className="h-3.5 w-3.5 rounded accent-zinc-900 dark:accent-zinc-100"
                  />
                  <span>包含全局代理配置</span>
                </label>

                <label className="inline-flex cursor-pointer items-center gap-2 text-xs text-zinc-700 dark:text-zinc-300">
                  <input
                    type="checkbox"
                    checked={includePushPairing}
                    onChange={(e) => setIncludePushPairing(e.target.checked)}
                    className="h-3.5 w-3.5 rounded accent-zinc-900 dark:accent-zinc-100"
                  />
                  <span>包含协同推送与 E2EE 配对密钥</span>
                </label>
              </div>
              <p className="text-[11px] leading-relaxed text-zinc-500 dark:text-zinc-400">
                已选邮箱关联的加密账密与记事本（共 {selectedVaultCount} 条 Vault
                条目）将随邮箱配置一并加密打包进 .mdock 文件与二维码。
              </p>
            </div>
          </div>

          {/* Passphrase Input */}
          <div>
            <div className="mb-1 flex items-center justify-between">
              <label className="text-xs font-medium text-zinc-700 dark:text-zinc-300">
                临时加密口令（至少 6 位，手机端解密时使用）
              </label>
              <div className="flex items-center gap-1.5">
                <button
                  type="button"
                  onClick={handleGeneratePassphrase}
                  className="inline-flex items-center gap-1 rounded-md border border-zinc-200 bg-white px-2 py-0.5 text-[11px] font-medium text-zinc-700 transition-colors hover:bg-zinc-100 dark:border-zinc-700 dark:bg-zinc-900 dark:text-zinc-200 dark:hover:bg-zinc-800"
                >
                  <Sparkles className="h-3 w-3" />
                  <span>随机生成口令</span>
                </button>
                <button
                  type="button"
                  onClick={() => void handleCopyPassphrase()}
                  disabled={!exportPassphrase}
                  className="inline-flex items-center gap-1 rounded-md border border-zinc-200 bg-white px-2 py-0.5 text-[11px] font-medium text-zinc-700 transition-colors hover:bg-zinc-100 disabled:opacity-40 dark:border-zinc-700 dark:bg-zinc-900 dark:text-zinc-200 dark:hover:bg-zinc-800"
                >
                  {copiedPass ? (
                    <>
                      <Check className="h-3 w-3 text-emerald-600 dark:text-emerald-400" />
                      <span>已复制</span>
                    </>
                  ) : (
                    <>
                      <Copy className="h-3 w-3" />
                      <span>复制</span>
                    </>
                  )}
                </button>
              </div>
            </div>

            <div className="relative flex items-center">
              <input
                type={showExportPass ? "text" : "password"}
                value={exportPassphrase}
                onChange={(e) => setExportPassphrase(e.target.value)}
                placeholder="输入至少 6 位口令，或点击「随机生成口令」"
                className="h-9 w-full rounded-lg border border-zinc-200/90 bg-white pr-9 pl-3 font-mono text-xs text-zinc-900 placeholder-zinc-400 focus:border-zinc-500 focus:outline-none dark:border-zinc-700/80 dark:bg-zinc-950 dark:text-zinc-100"
              />
              <button
                type="button"
                onClick={() => setShowExportPass((prev) => !prev)}
                className="absolute right-2.5 text-zinc-400 hover:text-zinc-700 dark:hover:text-zinc-200"
                title={showExportPass ? "隐藏口令" : "显示口令"}
              >
                {showExportPass ? (
                  <EyeOff className="h-3.5 w-3.5" />
                ) : (
                  <Eye className="h-3.5 w-3.5" />
                )}
              </button>
            </div>
          </div>

          <button
            type="button"
            onClick={() => void handleExport()}
            disabled={exporting}
            className="flex h-9 w-full items-center justify-center gap-1.5 rounded-lg bg-zinc-900 text-xs font-medium text-white shadow-2xs transition-colors hover:bg-zinc-800 disabled:opacity-50 dark:bg-zinc-100 dark:text-zinc-950 dark:hover:bg-zinc-200"
          >
            {exporting ? (
              <Loader2 className="h-3.5 w-3.5 animate-spin" />
            ) : (
              <QrCode className="h-3.5 w-3.5" />
            )}
            <span>生成加密二维码与备份文件</span>
          </button>

          {exportError && (
            <div className="flex items-start gap-2 rounded-xl border border-red-200/90 bg-red-50/80 px-3.5 py-2.5 text-xs text-red-800 dark:border-red-500/25 dark:bg-red-500/10 dark:text-red-300">
              <AlertCircle className="mt-0.5 h-3.5 w-3.5 shrink-0" />
              <span className="break-words">{exportError}</span>
            </div>
          )}

          {/* Generated QR & Download Card */}
          {exportOutput && (
            <div className="space-y-3 rounded-xl border border-zinc-200/90 bg-zinc-50/70 p-4 dark:border-zinc-800 dark:bg-zinc-950/60">
              <div className="flex flex-col items-center">
                {/* Pure white quiet-zone container for effortless scanning in dark mode */}
                <div className="rounded-xl border border-zinc-200 bg-white p-3 shadow-xs">
                  {qrDataUrl ? (
                    <img
                      src={qrDataUrl}
                      alt={`MailDock 加密配置二维码 ${chunkIndex + 1}/${totalChunks}`}
                      style={{ imageRendering: "pixelated" }}
                      className="block h-[228px] w-[228px]"
                    />
                  ) : qrRenderError ? (
                    <div className="flex h-[228px] w-[228px] items-center justify-center p-4 text-center text-xs text-red-600">
                      二维码渲染失败：{qrRenderError}
                    </div>
                  ) : (
                    <div className="flex h-[228px] w-[228px] items-center justify-center text-zinc-400">
                      <Loader2 className="h-6 w-6 animate-spin" />
                    </div>
                  )}
                </div>

                {/* Multi-chunk Carousel Controls */}
                {totalChunks > 1 ? (
                  <div className="mt-3 flex flex-wrap items-center justify-center gap-2">
                    <button
                      type="button"
                      onClick={() =>
                        setChunkIndex(
                          (prev) => (prev - 1 + totalChunks) % totalChunks
                        )
                      }
                      className="inline-flex h-7 items-center gap-0.5 rounded-md border border-zinc-200 bg-white px-2 text-xs font-medium text-zinc-700 hover:bg-zinc-100 dark:border-zinc-700 dark:bg-zinc-900 dark:text-zinc-200 dark:hover:bg-zinc-800"
                    >
                      <ChevronLeft className="h-3.5 w-3.5" />
                      <span>上一张</span>
                    </button>

                    <span className="min-w-[116px] text-center font-mono text-xs font-medium text-zinc-700 tabular-nums dark:text-zinc-300">
                      第 {chunkIndex + 1} / {totalChunks} 张二维码
                    </span>

                    <button
                      type="button"
                      onClick={() =>
                        setChunkIndex((prev) => (prev + 1) % totalChunks)
                      }
                      className="inline-flex h-7 items-center gap-0.5 rounded-md border border-zinc-200 bg-white px-2 text-xs font-medium text-zinc-700 hover:bg-zinc-100 dark:border-zinc-700 dark:bg-zinc-900 dark:text-zinc-200 dark:hover:bg-zinc-800"
                    >
                      <span>下一张</span>
                      <ChevronRight className="h-3.5 w-3.5" />
                    </button>

                    <button
                      type="button"
                      onClick={() => setAutoPlay((prev) => !prev)}
                      className="inline-flex h-7 items-center gap-1 rounded-md border border-zinc-200 bg-white px-2.5 text-xs font-medium text-zinc-700 hover:bg-zinc-100 dark:border-zinc-700 dark:bg-zinc-900 dark:text-zinc-200 dark:hover:bg-zinc-800"
                    >
                      {autoPlay ? (
                        <>
                          <Pause className="h-3 w-3" />
                          <span>暂停轮播</span>
                        </>
                      ) : (
                        <>
                          <Play className="h-3 w-3" />
                          <span>自动轮播</span>
                        </>
                      )}
                    </button>
                  </div>
                ) : (
                  <p className="mt-2.5 text-[11px] text-zinc-500 dark:text-zinc-400">
                    使用 MailDock Android 扫码并输入上方临时口令即可导入
                  </p>
                )}
              </div>

              <div className="flex flex-wrap items-center justify-between gap-2 border-t border-zinc-200/80 pt-3 dark:border-zinc-800">
                <div className="flex items-center gap-1.5 text-[11px] text-zinc-500 dark:text-zinc-400">
                  <ShieldCheck className="h-3.5 w-3.5 shrink-0 text-emerald-600 dark:text-emerald-400" />
                  <span>Argon2id + AES-256-GCM 离线本地加密</span>
                </div>
                <button
                  type="button"
                  onClick={handleDownloadMdock}
                  className="inline-flex h-8 items-center gap-1.5 rounded-lg border border-zinc-300 bg-white px-3 text-xs font-medium text-zinc-800 transition-colors hover:bg-zinc-100 dark:border-zinc-700 dark:bg-zinc-900 dark:text-zinc-100 dark:hover:bg-zinc-800"
                >
                  <Download className="h-3.5 w-3.5" />
                  <span>下载 .mdock 加密文件</span>
                </button>
              </div>
            </div>
          )}
        </div>
      ) : (
        <div className="space-y-4">
          {/* File Picker + Optional Paste Area */}
          <div className="space-y-2.5 rounded-xl border border-zinc-200/80 bg-zinc-50/50 p-3.5 dark:border-zinc-800 dark:bg-zinc-950/40">
            <div className="flex items-center justify-between gap-2">
              <div>
                <div className="text-xs font-semibold text-zinc-800 dark:text-zinc-200">
                  选择加密备份文件（.mdock / .json）
                </div>
                <div className="mt-0.5 text-[11px] text-zinc-500 dark:text-zinc-400">
                  支持从其他 MailDock 桌面端或手机端导出的加密备份（含各邮箱关联的账密与记事本）
                </div>
              </div>
              <input
                ref={fileInputRef}
                type="file"
                accept=".mdock,.json"
                onChange={(e) => void handleFileChange(e)}
                className="hidden"
              />
              <button
                type="button"
                onClick={() => fileInputRef.current?.click()}
                className="inline-flex h-8 shrink-0 items-center gap-1.5 rounded-lg border border-zinc-300 bg-white px-3 text-xs font-medium text-zinc-800 transition-colors hover:bg-zinc-100 dark:border-zinc-700 dark:bg-zinc-900 dark:text-zinc-100 dark:hover:bg-zinc-800"
              >
                <FileUp className="h-3.5 w-3.5" />
                <span>选择文件</span>
              </button>
            </div>

            {importFileName && (
              <div className="inline-flex items-center gap-1.5 rounded-md bg-emerald-500/12 px-2 py-1 text-[11px] font-medium text-emerald-700 dark:bg-emerald-500/20 dark:text-emerald-300">
                <CheckCircle2 className="h-3.5 w-3.5" />
                <span>已加载：{importFileName}</span>
              </div>
            )}

            <textarea
              rows={3}
              value={sealedJsonText}
              onChange={(e) => {
                setSealedJsonText(e.target.value);
                if (!e.target.value.trim()) {
                  setImportFileName(null);
                }
              }}
              placeholder='或直接粘贴加密 JSON 内容（{"v":1,"kdf":"argon2id",...}）'
              className="w-full resize-none rounded-lg border border-zinc-200 bg-white p-2.5 font-mono text-[11px] text-zinc-800 placeholder-zinc-400 focus:border-zinc-500 focus:outline-none dark:border-zinc-700 dark:bg-zinc-900 dark:text-zinc-200"
            />
          </div>

          {/* Decryption Passphrase */}
          <div>
            <label className="mb-1 block text-xs font-medium text-zinc-700 dark:text-zinc-300">
              解密口令
            </label>
            <div className="relative flex items-center">
              <input
                type={showImportPass ? "text" : "password"}
                value={importPassphrase}
                onChange={(e) => setImportPassphrase(e.target.value)}
                placeholder="输入导出时设置的临时口令"
                className="h-9 w-full rounded-lg border border-zinc-200/90 bg-white pr-9 pl-3 font-mono text-xs text-zinc-900 placeholder-zinc-400 focus:border-zinc-500 focus:outline-none dark:border-zinc-700/80 dark:bg-zinc-950 dark:text-zinc-100"
              />
              <button
                type="button"
                onClick={() => setShowImportPass((prev) => !prev)}
                className="absolute right-2.5 text-zinc-400 hover:text-zinc-700 dark:hover:text-zinc-200"
                title={showImportPass ? "隐藏口令" : "显示口令"}
              >
                {showImportPass ? (
                  <EyeOff className="h-3.5 w-3.5" />
                ) : (
                  <Eye className="h-3.5 w-3.5" />
                )}
              </button>
            </div>
          </div>

          {/* Conflict Strategy Radio */}
          <div>
            <label className="mb-1.5 block text-xs font-medium text-zinc-700 dark:text-zinc-300">
              遇到已存在邮箱时的处理方式
            </label>
            <div className="grid grid-cols-2 gap-2">
              <label
                className={`flex cursor-pointer items-start gap-2 rounded-xl border p-2.5 transition-colors ${
                  updateExisting
                    ? "border-zinc-900 bg-zinc-900/5 dark:border-zinc-100 dark:bg-zinc-100/10"
                    : "border-zinc-200/90 bg-white hover:bg-zinc-50 dark:border-zinc-800 dark:bg-zinc-950 dark:hover:bg-zinc-800/60"
                }`}
              >
                <input
                  type="radio"
                  name="import-conflict-strategy"
                  checked={updateExisting}
                  onChange={() => setUpdateExisting(true)}
                  className="mt-0.5 accent-zinc-900 dark:accent-zinc-100"
                />
                <div>
                  <div className="text-xs font-medium text-zinc-900 dark:text-zinc-100">
                    更新已有邮箱凭据与备注
                  </div>
                  <div className="mt-0.5 text-[10.5px] text-zinc-500 dark:text-zinc-400">
                    覆盖同名邮箱的授权码、标签及代理配置
                  </div>
                </div>
              </label>

              <label
                className={`flex cursor-pointer items-start gap-2 rounded-xl border p-2.5 transition-colors ${
                  !updateExisting
                    ? "border-zinc-900 bg-zinc-900/5 dark:border-zinc-100 dark:bg-zinc-100/10"
                    : "border-zinc-200/90 bg-white hover:bg-zinc-50 dark:border-zinc-800 dark:bg-zinc-950 dark:hover:bg-zinc-800/60"
                }`}
              >
                <input
                  type="radio"
                  name="import-conflict-strategy"
                  checked={!updateExisting}
                  onChange={() => setUpdateExisting(false)}
                  className="mt-0.5 accent-zinc-900 dark:accent-zinc-100"
                />
                <div>
                  <div className="text-xs font-medium text-zinc-900 dark:text-zinc-100">
                    跳过已有邮箱
                  </div>
                  <div className="mt-0.5 text-[10.5px] text-zinc-500 dark:text-zinc-400">
                    仅添加本机不存在的新邮箱，保留原配置
                  </div>
                </div>
              </label>
            </div>
          </div>

          <button
            type="button"
            onClick={() => void handleImport()}
            disabled={importing}
            className="flex h-9 w-full items-center justify-center gap-1.5 rounded-lg bg-zinc-900 text-xs font-medium text-white shadow-2xs transition-colors hover:bg-zinc-800 disabled:opacity-50 dark:bg-zinc-100 dark:text-zinc-950 dark:hover:bg-zinc-200"
          >
            {importing ? (
              <Loader2 className="h-3.5 w-3.5 animate-spin" />
            ) : (
              <Upload className="h-3.5 w-3.5" />
            )}
            <span>解密并导入</span>
          </button>

          {importError && (
            <div className="flex items-start gap-2 rounded-xl border border-red-200/90 bg-red-50/80 px-3.5 py-2.5 text-xs text-red-800 dark:border-red-500/25 dark:bg-red-500/10 dark:text-red-300">
              <AlertCircle className="mt-0.5 h-3.5 w-3.5 shrink-0" />
              <span className="break-words">{importError}</span>
            </div>
          )}

          {importReport && (
            <div className="space-y-1.5 rounded-xl border border-emerald-200/90 bg-emerald-50/80 px-3.5 py-3 text-xs text-emerald-900 dark:border-emerald-500/25 dark:bg-emerald-500/10 dark:text-emerald-200">
              <div className="flex items-center gap-1.5 font-semibold">
                <CheckCircle2 className="h-4 w-4 shrink-0 text-emerald-600 dark:text-emerald-400" />
                <span>
                  导入完成：新增 {importReport.added} 个，更新{" "}
                  {importReport.updated} 个，跳过 {importReport.skipped} 个
                </span>
              </div>
              {(importReport.proxyImported ||
                importReport.pushPairingImported) && (
                <div className="flex flex-wrap gap-1.5 pl-5.5 text-[11px]">
                  {importReport.proxyImported && (
                    <span className="rounded-md bg-emerald-600/15 px-2 py-0.5 font-medium dark:bg-emerald-400/15">
                      已同步全局代理配置
                    </span>
                  )}
                  {importReport.pushPairingImported && (
                    <span className="rounded-md bg-emerald-600/15 px-2 py-0.5 font-medium dark:bg-emerald-400/15">
                      已同步协同推送与 E2EE 配对密钥
                    </span>
                  )}
                </div>
              )}
            </div>
          )}
        </div>
      )}
    </div>
  );
}
