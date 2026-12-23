export type Profile = {
  city: string;
  diet: string;
  budget: number | null;
  allergens: string[];
  address: string;
  lat: number;
  lng: number;
};
export type Options = {
  cities: string[];
  diets: string[];
  allergens: string[];
};
export type Dish = {
  id: string;
  restaurant_id: string;
  restaurant: string;
  name: string;
  rating: number;
  price: number;
  eta_minutes: number;
  spice_level: number;
  veg_type: string;
  jain_friendly: boolean;
  allergens: string[];
};
export type Cart = {
  items: { dish: Dish; quantity: number }[];
  total: number;
  eta_minutes: number;
};
export type Venue = {
  id: string;
  name: string;
  cuisine: string;
  rating: number;
  match: Dish;
};
export type Order = {
  order_id: string;
  restaurant: string;
  total: number;
  status: string;
  items: { dish_id: string; dish_name: string; quantity: number }[];
  placed_at: string;
};
export type Reply = { kind: string; message: string; data?: Cart | Order };
export const money = (n: number) => "₹" + n.toLocaleString("en-IN");
export const fail = (err: unknown) =>
  err instanceof Error ? err.message : "Couldn’t reach Twiggy.";
async function csrf() {
  const r = await fetch("/api/csrf");
  if (!r.ok) throw Error("Session unavailable. Refresh and try again.");
  return {
    "X-CSRF-TOKEN": (await r.json()).token,
    "Content-Type": "application/json",
  };
}
export async function api<T>(
  path: string,
  body?: unknown,
  method = "POST",
): Promise<T> {
  const r = await fetch(
    "/api/" + path,
    body === undefined
      ? {}
      : { method, headers: await csrf(), body: JSON.stringify(body) },
  );
  if (!r.ok) {
    if (r.status === 401 && path !== "profile" && path !== "login")
      location.reload();
    const e = await r.json().catch(() => null);
    throw Error(e?.error || "Request failed (" + r.status + ").");
  }
  const data = await r.text();
  return JSON.parse(data || "null");
}
export const tool = <T>(name: string, args: unknown = {}) =>
  api<T>("tools/" + name, args);
export async function chat(
  message: string,
  onTool: (name: string) => void,
): Promise<Reply> {
  const r = await fetch("/api/chat", {
    method: "POST",
    headers: await csrf(),
    body: JSON.stringify({ message }),
  });
  if (!r.ok || !r.body) throw Error("Chat unavailable. Check your session.");
  const reader = r.body.pipeThrough(new TextDecoderStream()).getReader();
  let buffer = "";
  for (;;) {
    const { done, value } = await reader.read();
    if (done) break;
    buffer += value;
    const events = buffer.split(/\r?\n\r?\n/);
    buffer = events.pop() || "";
    for (const event of events) {
      const [type, line] = event.split(/\r?\n/);
      if (!line?.startsWith("data:")) continue;
      const data = JSON.parse(line.slice(5));
      if (type === "event:tool") onTool(data.name);
      if (type === "event:reply") return data;
      if (type === "event:failure") throw Error(data.message);
    }
  }
  throw Error("Stream disconnected. Check orders before retrying.");
}
