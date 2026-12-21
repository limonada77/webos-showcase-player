import "jsr:@supabase/functions-js/edge-runtime.d.ts";
import { createClient } from "npm:@supabase/supabase-js@2";

const ADMIN_KEY_HASH = "3221a2f2949943ec9ad8150382932b6962d6052484d749c1996319c315cc0db2";

async function sha256Hex(input: string): Promise<string> {
  const data = new TextEncoder().encode(input);
  const digest = await crypto.subtle.digest("SHA-256", data);
  return Array.from(new Uint8Array(digest))
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}

Deno.serve(async (req: Request) => {
  const headers = {
    "Content-Type": "application/json",
    "Access-Control-Allow-Origin": "*",
    "Access-Control-Allow-Headers": "content-type,x-admin-key",
    "Access-Control-Allow-Methods": "POST,OPTIONS",
    "Cache-Control": "no-store",
  };

  if (req.method === "OPTIONS") {
    return new Response("ok", { headers });
  }

  if (req.method !== "POST") {
    return new Response(
      JSON.stringify({ error: "method_not_allowed" }),
      { status: 405, headers },
    );
  }

  let body: {
    action?: string;
    device_hash?: string;
    profile?: string;
  };

  try {
    body = await req.json();
  } catch {
    return new Response(
      JSON.stringify({ error: "invalid_json" }),
      { status: 400, headers },
    );
  }

  const deviceHash = String(body.device_hash || "").trim().toLowerCase();

  if (!/^[a-f0-9]{64}$/.test(deviceHash)) {
    return new Response(
      JSON.stringify({ error: "invalid_device_hash" }),
      { status: 400, headers },
    );
  }

  const adminKey = (req.headers.get("x-admin-key") || "").trim();
  const action = String(body.action || "get").trim().toLowerCase();

  const db = createClient(
    Deno.env.get("SUPABASE_URL")!,
    Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!,
  );

  const configKey = "player:" + deviceHash;

  if (action === "set") {
    if (!adminKey || (await sha256Hex(adminKey)) !== ADMIN_KEY_HASH) {
      return new Response(
        JSON.stringify({ error: "unauthorized" }),
        { status: 401, headers },
      );
    }

    const profile = String(body.profile || "").trim().toLowerCase();

    if (!["default", "optimized"].includes(profile)) {
      return new Response(
        JSON.stringify({ error: "invalid_profile" }),
        { status: 400, headers },
      );
    }

    const now = new Date().toISOString();
    const value = JSON.stringify({
      profile,
      updated_at: now,
    });

    const { error } = await db
      .from("app_config")
      .upsert(
        {
          key: configKey,
          value,
          updated_at: now,
        },
        { onConflict: "key" },
      );

    if (error) {
      return new Response(
        JSON.stringify({ error: "db_error", detail: error.message }),
        { status: 500, headers },
      );
    }

    return new Response(
      JSON.stringify({ ok: true, device_hash: deviceHash, profile, updated_at: now }),
      { status: 200, headers },
    );
  }

  if (action !== "get") {
    return new Response(
      JSON.stringify({ error: "invalid_action" }),
      { status: 400, headers },
    );
  }

  const { data, error } = await db
    .from("app_config")
    .select("value,updated_at")
    .eq("key", configKey)
    .maybeSingle();

  if (error) {
    return new Response(
      JSON.stringify({ error: "db_error" }),
      { status: 500, headers },
    );
  }

  let profile = "default";
  let updatedAt: string | null = null;

  if (data?.value) {
    try {
      const stored = JSON.parse(String(data.value));
      if (stored?.profile === "optimized") profile = "optimized";
      if (stored?.profile === "default") profile = "default";
      updatedAt = stored?.updated_at || data.updated_at || null;
    } catch {
      profile = "default";
    }
  }

  return new Response(
    JSON.stringify({ ok: true, profile, updated_at: updatedAt }),
    { status: 200, headers },
  );
});
