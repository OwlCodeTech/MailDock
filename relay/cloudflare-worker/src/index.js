/**
 * MailDock Lightweight Push Relay (Cloudflare Workers, Zero-Dependency)
 *
 * Security model:
 * - Mailbox credentials NEVER pass through this relay.
 * - MailDock Desktop encrypts OTP notifications end-to-end (AES-256-GCM) before
 *   sending them here; this worker forwards only opaque envelopes.
 * - For FCM, messages are sent strictly as high-priority data-only payloads so
 *   plaintext verification codes never appear in FCM `notification` fields.
 */

const MAX_BODY_BYTES = 16 * 1024; // 16 KiB
const FCM_SCOPE = "https://www.googleapis.com/auth/firebase.messaging";
const GOOGLE_TOKEN_URL = "https://oauth2.googleapis.com/token";
const ALLOWED_CHANNELS = new Set(["fcm", "webhook", "ntfy"]);

/** @type {{ cacheKey: string, accessToken: string, expiresAtMs: number } | null} */
let cachedGoogleToken = null;

function jsonResponse(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: {
      "content-type": "application/json; charset=utf-8",
      "cache-control": "no-store",
    },
  });
}

/**
 * Constant-time string comparison using SHA-256 digests so neither token length
 * nor prefix mismatches leak timing information.
 */
async function timingSafeEqual(a, b) {
  const encoder = new TextEncoder();
  const [hashA, hashB] = await Promise.all([
    crypto.subtle.digest("SHA-256", encoder.encode(a)),
    crypto.subtle.digest("SHA-256", encoder.encode(b)),
  ]);
  const bytesA = new Uint8Array(hashA);
  const bytesB = new Uint8Array(hashB);
  let diff = 0;
  for (let i = 0; i < bytesA.length; i++) {
    diff |= bytesA[i] ^ bytesB[i];
  }
  return diff === 0;
}

function base64UrlEncodeBytes(bytes) {
  let binary = "";
  for (let i = 0; i < bytes.length; i++) {
    binary += String.fromCharCode(bytes[i]);
  }
  return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/g, "");
}

function base64UrlEncodeJson(obj) {
  const bytes = new TextEncoder().encode(JSON.stringify(obj));
  return base64UrlEncodeBytes(bytes);
}

function pemToPkcs8Bytes(pem) {
  const normalized = pem
    .replace(/\\n/g, "\n")
    .replace(/-----BEGIN PRIVATE KEY-----/g, "")
    .replace(/-----END PRIVATE KEY-----/g, "")
    .replace(/\s+/g, "");
  const binary = atob(normalized);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) {
    bytes[i] = binary.charCodeAt(i);
  }
  return bytes;
}

async function getGoogleAccessToken(env) {
  const projectId = env.FCM_PROJECT_ID?.trim();
  const clientEmail = env.FCM_CLIENT_EMAIL?.trim();
  const privateKeyPem = env.FCM_PRIVATE_KEY;

  if (!projectId || !clientEmail || !privateKeyPem) {
    throw new Error(
      "Missing FCM secrets (FCM_PROJECT_ID, FCM_CLIENT_EMAIL, FCM_PRIVATE_KEY)"
    );
  }

  const cacheKey = `${projectId}:${clientEmail}`;
  const nowMs = Date.now();
  if (
    cachedGoogleToken &&
    cachedGoogleToken.cacheKey === cacheKey &&
    cachedGoogleToken.expiresAtMs - nowMs > 60_000
  ) {
    return cachedGoogleToken.accessToken;
  }

  const nowSec = Math.floor(nowMs / 1000);
  const header = { alg: "RS256", typ: "JWT" };
  const claimSet = {
    iss: clientEmail,
    scope: FCM_SCOPE,
    aud: GOOGLE_TOKEN_URL,
    iat: nowSec,
    exp: nowSec + 3600,
  };

  const signingInput = `${base64UrlEncodeJson(header)}.${base64UrlEncodeJson(claimSet)}`;
  const key = await crypto.subtle.importKey(
    "pkcs8",
    pemToPkcs8Bytes(privateKeyPem),
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["sign"]
  );

  const signature = await crypto.subtle.sign(
    "RSASSA-PKCS1-v1_5",
    key,
    new TextEncoder().encode(signingInput)
  );
  const assertion = `${signingInput}.${base64UrlEncodeBytes(new Uint8Array(signature))}`;

  const tokenRes = await fetch(GOOGLE_TOKEN_URL, {
    method: "POST",
    headers: { "content-type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion,
    }),
  });

  if (!tokenRes.ok) {
    const errText = await tokenRes.text().catch(() => "");
    throw new Error(
      `Google OAuth2 token exchange failed (${tokenRes.status}): ${errText.slice(0, 200)}`
    );
  }

  const tokenData = await tokenRes.json();
  if (!tokenData?.access_token) {
    throw new Error("Google OAuth2 response missing access_token");
  }

  const expiresInSec = Number(tokenData.expires_in) || 3600;
  cachedGoogleToken = {
    cacheKey,
    accessToken: tokenData.access_token,
    expiresAtMs: nowMs + expiresInSec * 1000,
  };
  return tokenData.access_token;
}

async function readBoundedText(request, maxBytes) {
  const contentLength = request.headers.get("content-length");
  if (contentLength !== null) {
    const declared = Number.parseInt(contentLength, 10);
    if (Number.isFinite(declared) && declared > maxBytes) {
      return { ok: false, status: 413, error: "Payload exceeds 16KB limit" };
    }
  }

  const buf = await request.arrayBuffer();
  if (buf.byteLength === 0) {
    return { ok: false, status: 400, error: "Empty request body" };
  }
  if (buf.byteLength > maxBytes) {
    return { ok: false, status: 413, error: "Payload exceeds 16KB limit" };
  }

  return { ok: true, text: new TextDecoder().decode(buf) };
}

function validatePushBody(body) {
  if (!body || typeof body !== "object" || Array.isArray(body)) {
    return "Request body must be a JSON object";
  }
  if (body.v !== 1) {
    return "Unsupported payload version (expected v: 1)";
  }
  if (typeof body.channel !== "string" || !ALLOWED_CHANNELS.has(body.channel)) {
    return "Invalid channel (expected fcm, webhook, or ntfy)";
  }
  if (
    body.deviceToken !== undefined &&
    body.deviceToken !== null &&
    typeof body.deviceToken !== "string"
  ) {
    return "deviceToken must be a string or null";
  }
  if (typeof body.encrypted !== "boolean") {
    return "encrypted must be a boolean";
  }
  if (body.encrypted) {
    if (
      !body.envelope ||
      typeof body.envelope !== "object" ||
      Array.isArray(body.envelope)
    ) {
      return "Encrypted push requires an envelope object";
    }
  } else {
    if (
      !body.payload ||
      typeof body.payload !== "object" ||
      Array.isArray(body.payload)
    ) {
      return "Unencrypted push requires a payload object";
    }
  }
  return null;
}

async function dispatchFcm(body, env) {
  const deviceToken =
    typeof body.deviceToken === "string" ? body.deviceToken.trim() : "";
  if (!deviceToken) {
    return jsonResponse(
      { ok: false, error: "FCM channel requires a non-empty deviceToken" },
      400
    );
  }

  const projectId = env.FCM_PROJECT_ID?.trim();
  if (!projectId) {
    return jsonResponse(
      { ok: false, error: "FCM_PROJECT_ID is not configured on this worker" },
      500
    );
  }

  const fcmUrl = `https://fcm.googleapis.com/v1/projects/${encodeURIComponent(projectId)}/messages:send`;
  const fcmPayload = {
    message: {
      token: deviceToken,
      android: {
        priority: "HIGH",
        ttl: "120s",
      },
      data: {
        maildock_payload: JSON.stringify(body),
      },
    },
  };

  let accessToken = await getGoogleAccessToken(env);
  let fcmRes = await fetch(fcmUrl, {
    method: "POST",
    headers: {
      authorization: `Bearer ${accessToken}`,
      "content-type": "application/json; charset=utf-8",
    },
    body: JSON.stringify(fcmPayload),
  });

  // Retry once if a cached OAuth2 token was invalidated early
  if (fcmRes.status === 401) {
    cachedGoogleToken = null;
    accessToken = await getGoogleAccessToken(env);
    fcmRes = await fetch(fcmUrl, {
      method: "POST",
      headers: {
        authorization: `Bearer ${accessToken}`,
        "content-type": "application/json; charset=utf-8",
      },
      body: JSON.stringify(fcmPayload),
    });
  }

  if (!fcmRes.ok) {
    const detail = await fcmRes.text().catch(() => "");
    return jsonResponse(
      {
        ok: false,
        error: `FCM upstream returned HTTP ${fcmRes.status}`,
        detail: detail.slice(0, 300),
      },
      502
    );
  }

  const result = await fcmRes.json().catch(() => ({}));
  return jsonResponse({
    ok: true,
    channel: "fcm",
    messageId: result?.name ?? null,
  });
}

async function dispatchWebhookForward(body, env) {
  const forwardUrl = env.WEBHOOK_FORWARD_URL?.trim();
  if (!forwardUrl) {
    return jsonResponse(
      {
        ok: false,
        error:
          "WEBHOOK_FORWARD_URL is not configured for webhook/ntfy forwarding",
      },
      400
    );
  }

  let parsedUrl;
  try {
    parsedUrl = new URL(forwardUrl);
  } catch {
    return jsonResponse(
      { ok: false, error: "Configured WEBHOOK_FORWARD_URL is invalid" },
      500
    );
  }
  if (parsedUrl.protocol !== "https:") {
    return jsonResponse(
      { ok: false, error: "WEBHOOK_FORWARD_URL must use HTTPS" },
      500
    );
  }

  const headers = {
    "content-type": "application/json; charset=utf-8",
  };
  if (env.WEBHOOK_FORWARD_TOKEN?.trim()) {
    headers.authorization = `Bearer ${env.WEBHOOK_FORWARD_TOKEN.trim()}`;
  }
  if (body.channel === "ntfy") {
    headers.Title = "MailDock";
    headers.Tags = "key";
  }

  const upstream = await fetch(parsedUrl.toString(), {
    method: "POST",
    headers,
    body: JSON.stringify(body),
  });

  if (!upstream.ok) {
    const detail = await upstream.text().catch(() => "");
    return jsonResponse(
      {
        ok: false,
        error: `Forward target returned HTTP ${upstream.status}`,
        detail: detail.slice(0, 300),
      },
      502
    );
  }

  return jsonResponse({ ok: true, channel: body.channel });
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    const pathname = url.pathname;

    if (request.method === "GET" && pathname === "/health") {
      return jsonResponse({ ok: true, service: "maildock-push-relay" });
    }

    if (pathname !== "/v1/push" && pathname !== "/") {
      return jsonResponse({ ok: false, error: "Not found" }, 404);
    }

    if (request.method !== "POST") {
      return jsonResponse({ ok: false, error: "Method not allowed" }, 405);
    }

    const expectedToken = env.RELAY_TOKEN?.trim();
    if (!expectedToken) {
      return jsonResponse(
        { ok: false, error: "RELAY_TOKEN secret is not configured" },
        500
      );
    }

    const authHeader = request.headers.get("authorization") || "";
    const match = /^Bearer\s+(.+)$/i.exec(authHeader);
    if (!match || !(await timingSafeEqual(match[1].trim(), expectedToken))) {
      return jsonResponse({ ok: false, error: "Unauthorized" }, 401);
    }

    const raw = await readBoundedText(request, MAX_BODY_BYTES);
    if (!raw.ok) {
      return jsonResponse({ ok: false, error: raw.error }, raw.status);
    }

    let body;
    try {
      body = JSON.parse(raw.text);
    } catch {
      return jsonResponse({ ok: false, error: "Invalid JSON body" }, 400);
    }

    const validationError = validatePushBody(body);
    if (validationError) {
      return jsonResponse({ ok: false, error: validationError }, 400);
    }

    try {
      if (body.channel === "fcm") {
        return await dispatchFcm(body, env);
      }
      return await dispatchWebhookForward(body, env);
    } catch (err) {
      const message = err instanceof Error ? err.message : String(err);
      return jsonResponse({ ok: false, error: message }, 500);
    }
  },
};
