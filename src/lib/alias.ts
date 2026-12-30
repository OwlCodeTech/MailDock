const ALIAS_ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789";

function randomInt(max: number): number {
  if (max <= 1) return 0;
  const maxUint32 = 0x1_0000_0000;
  const limit = maxUint32 - (maxUint32 % max);
  const buf = new Uint32Array(1);
  let value = 0;
  do {
    crypto.getRandomValues(buf);
    value = buf[0];
  } while (value >= limit);
  return value % max;
}

function randomToken(length: number): string {
  let out = "";
  for (let i = 0; i < length; i += 1) {
    out += ALIAS_ALPHABET[randomInt(ALIAS_ALPHABET.length)];
  }
  return out;
}

/**
 * Normalizes a user-entered custom alias domain (trim, strip leading `@`, lowercase).
 * Authoritative DNS validation is enforced by the Rust backend on save.
 */
export function normalizeAliasDomainInput(raw: string): string {
  const trimmed = raw.trim();
  if (!trimmed) return "";
  const withoutAt = trimmed.startsWith("@")
    ? trimmed.slice(1).trim()
    : trimmed;
  return withoutAt.toLowerCase();
}

function parseRecipientAddresses(raw: string): string[] {
  if (!raw) return [];
  const out: string[] = [];
  const seen = new Set<string>();

  for (const part of raw.split(/[,;]/)) {
    const trimmed = part.trim();
    if (!trimmed) continue;

    const lt = trimmed.lastIndexOf("<");
    const gt = trimmed.lastIndexOf(">");
    const candidate =
      lt !== -1 && gt !== -1 && lt < gt
        ? trimmed.slice(lt + 1, gt).trim()
        : trimmed.replace(/^["'<>]+|["'<>]+$/g, "").trim();

    const atIdx = candidate.indexOf("@");
    if (atIdx <= 0) continue;
    const local = candidate.slice(0, atIdx);
    const host = candidate.slice(atIdx + 1);
    if (!local || !host || host.includes("@") || /\s/.test(candidate)) {
      continue;
    }

    const normalized = candidate.toLowerCase();
    if (!seen.has(normalized)) {
      seen.add(normalized);
      out.push(normalized);
    }
  }

  return out;
}

/**
 * Extracts the original recipient alias from `toRaw` when it differs from `accountEmail`.
 * Mirrors Rust `maildock_core::models::extract_recipient_alias` 1:1.
 */
export function extractRecipientAlias(
  toRaw: string,
  accountEmail: string,
  aliasDomains: readonly string[]
): string | null {
  const recipients = parseRecipientAddresses(toRaw);
  if (recipients.length === 0) return null;

  const accountLower = accountEmail.trim().toLowerCase();
  const normalizedDomains = aliasDomains
    .map(normalizeAliasDomainInput)
    .filter(Boolean);

  // Priority 1: configured custom alias domain match (differing from accountEmail).
  if (normalizedDomains.length > 0) {
    for (const addr of recipients) {
      if (addr === accountLower) continue;
      const atIdx = addr.indexOf("@");
      if (atIdx <= 0) continue;
      const host = addr.slice(atIdx + 1);
      if (normalizedDomains.includes(host)) {
        return addr;
      }
    }
  }

  // Priority 2: same-host +tag subaddress (e.g., alice+github@gmail.com).
  const acctAtIdx = accountLower.indexOf("@");
  if (acctAtIdx > 0) {
    const acctLocal = accountLower.slice(0, acctAtIdx);
    const acctHost = accountLower.slice(acctAtIdx + 1);
    if (acctLocal && acctHost) {
      const prefix = `${acctLocal}+`;
      for (const addr of recipients) {
        const atIdx = addr.indexOf("@");
        if (atIdx <= 0) continue;
        const local = addr.slice(0, atIdx);
        const host = addr.slice(atIdx + 1);
        if (
          host === acctHost &&
          local.startsWith(prefix) &&
          local.length > prefix.length
        ) {
          return addr;
        }
      }
    }
  }

  // Priority 3: single-recipient catch-all fallback when recipient != accountEmail.
  if (recipients.length === 1 && recipients[0] !== accountLower) {
    return recipients[0];
  }

  return null;
}

/**
 * Generates an isolated catch-all alias email for a configured domain.
 * - With an ASCII service title slug (>= 2 chars): `${slug}-${random4}@${cleanDomain}`
 * - Otherwise (empty or pure non-ASCII title): `${random8}@${cleanDomain}`
 */
export function generateDomainAlias(
  domain: string,
  serviceTitle?: string
): string {
  const cleanDomain = normalizeAliasDomainInput(domain);
  if (!cleanDomain) return "";

  const slug = (serviceTitle ?? "")
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, "-")
    .replace(/^-+|-+$/g, "")
    .slice(0, 16)
    .replace(/-+$/g, "");

  if (slug.length >= 2) {
    return `${slug}-${randomToken(4)}@${cleanDomain}`;
  }
  return `${randomToken(8)}@${cleanDomain}`;
}
