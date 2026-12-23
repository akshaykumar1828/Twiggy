import { useState, useEffect, useRef } from "react";
import { createRoot } from "react-dom/client";
import {
  HashRouter,
  Routes,
  Route,
  NavLink,
  useNavigate,
} from "react-router-dom";
import {
  Soup,
  Sparkles,
  ShoppingBag,
  MapPin,
  Utensils,
  ArrowUp,
  History,
  UserRound,
  Minus,
  Plus,
  LogOut,
  Star,
  Clock3,
  X,
  Search,
  ArrowLeft,
  ShieldCheck,
} from "lucide-react";
import {
  api,
  tool,
  chat,
  fail,
  money,
  Cart,
  Order,
  Profile,
  Dish,
  Options,
  Venue,
} from "./api";
import { ProfileForm, diets } from "./ProfileForm";
import "./style.css";

const Logo = () => (
  <strong className="logo">
    <Soup size={30} strokeWidth={2.4} />
    twiggy
  </strong>
);
const empty: Cart = { items: [], total: 0, eta_minutes: 0 };
const terminal = (s: string) => ["DELIVERED", "CANCELLED"].includes(s);
const label = (s: string) => s.toLowerCase().replaceAll("_", " ");
const stat = (dish: Dish) => (
  <small>
    {dish.veg_type} · Spice {dish.spice_level}/5 · {dish.eta_minutes} min
    <br />
    Listed allergens: {dish.allergens.join(", ") || "none"}
  </small>
);

function Browse({ add }: { add: (id: string) => void }) {
  const [query, setQuery] = useState("");
  const [eta, setEta] = useState("");
  const [price, setPrice] = useState("");
  const [rating, setRating] = useState("");
  const [venue, setVenue] = useState<Venue>();
  const [results, setResults] = useState<{
    restaurants: Venue[];
    dishes: Dish[];
  }>();
  const [error, setError] = useState("");
  useEffect(() => {
    let active = true;
    setResults(undefined);
    setError("");
    const timeout = setTimeout(
      () =>
        tool<{ restaurants: Venue[]; dishes: Dish[] }>(
          venue ? "get_menu" : "search_restaurants",
          {
            ...(eta && { max_eta_minutes: Number(eta) }),
            ...(price && { max_price: Number(price) }),
            ...(rating && { min_rating: Number(rating) }),
            ...(venue && { restaurant_id: venue.id }),
            ...(query.trim() && { query: query.trim() }),
          },
        )
          .then((r) => {
            if (active) setResults(r);
          })
          .catch((e) => {
            if (active) setError(fail(e));
          }),
      200,
    );
    return () => {
      active = false;
      clearTimeout(timeout);
    };
  }, [query, venue, eta, price, rating]);
  return (
    <section className="panel">
      {venue && (
        <button
          className="link"
          onClick={() => {
            setVenue(undefined);
            setQuery("");
          }}
        >
          <ArrowLeft size={15} /> Restaurants
        </button>
      )}
      <h2>{venue?.name || "Explore nearby"}</h2>
      <label className="search">
        <Search size={18} />
        <input
          aria-label="Search menus"
          value={query}
          onChange={(e) => setQuery(e.target.value)}
          maxLength={120}
          placeholder={
            venue ? "Search this menu" : "Dish, cuisine or restaurant"
          }
        />
      </label>
      <div className="filters">
        <select
          aria-label="Maximum price"
          value={price}
          onChange={(e) => setPrice(e.target.value)}
        >
          <option value="">Any price</option>
          {[150, 250, 300, 500].map((n) => (
            <option key={n} value={n}>
              Up to ₹{n}
            </option>
          ))}
        </select>
        <select
          aria-label="Delivery time"
          value={eta}
          onChange={(e) => setEta(e.target.value)}
        >
          <option value="">Any ETA</option>
          {[20, 30, 45, 60].map((n) => (
            <option key={n} value={n}>
              ≤ {n} min
            </option>
          ))}
        </select>
        <select
          aria-label="Restaurant rating"
          value={rating}
          onChange={(e) => setRating(e.target.value)}
        >
          <option value="">Any rating</option>
          {[3.5, 4, 4.5].map((n) => (
            <option key={n} value={n}>
              ★ {n}+
            </option>
          ))}
        </select>
      </div>
      {error ? (
        <p role="alert">{error}</p>
      ) : !results ? (
        <p>Checking menus…</p>
      ) : results.dishes.length === 0 ? (
        <p>No matches for this search and your saved preferences.</p>
      ) : venue ? (
        results.dishes.map((d) => (
          <article key={d.id}>
            <div>
              <b>{d.name}</b>
              {stat(d)}
            </div>
            <button
              className="secondary"
              aria-label={"Add " + d.name}
              onClick={() => add(d.id)}
            >
              {money(d.price)} <Plus size={15} />
            </button>
          </article>
        ))
      ) : (
        results.restaurants.map((v) => (
          <button
            className="venue"
            key={v.id}
            onClick={() => {
              setVenue(v);
              setQuery("");
            }}
          >
            <span>
              <b>{v.name}</b>
              <small>
                {v.cuisine} · {v.match.name} · {money(v.match.price)}
              </small>
            </span>
            <span className="rating">
              <Star size={14} fill="currentColor" />
              {v.rating}
              <small>{v.match.eta_minutes} min</small>
            </span>
          </button>
        ))
      )}
    </section>
  );
}

function OrderCard({
  order,
  cancel,
}: {
  order: Order;
  cancel: (id: string) => void;
}) {
  return (
    <article>
      <div>
        <b>{order.restaurant}</b>
        <small>
          {order.items.map((x) => x.quantity + " × " + x.dish_name).join(", ")}{" "}
          · {money(order.total)}
        </small>
        {order.status !== "CANCELLED" && (
          <div className="progress-track" aria-label={label(order.status)}>
            {[
              "PLACED",
              "ACCEPTED",
              "PREPARING",
              "OUT_FOR_DELIVERY",
              "DELIVERED",
            ].map((step, i, steps) => (
              <span
                key={step}
                title={label(step)}
                className={i <= steps.indexOf(order.status) ? "done" : ""}
              />
            ))}
          </div>
        )}
        <small>{new Date(order.placed_at).toLocaleString("en-IN")}</small>
        {["PLACED", "ACCEPTED"].includes(order.status) && (
          <button className="link mt-2" onClick={() => cancel(order.order_id)}>
            Cancel order
          </button>
        )}
      </div>
      <span className="badge">{label(order.status)}</span>
    </article>
  );
}

type Turn = {
  user?: string;
  answer?: string;
  tools?: string[];
  kind?: string;
  preview?: Cart;
};

function Workspace({
  profile,
  options,
  save,
}: {
  profile: Profile;
  options: Options;
  save: (p: Profile | null) => void;
}) {
  const go = useNavigate();
  const [cart, setCart] = useState(empty),
    [orders, setOrders] = useState<Order[]>([]);
  const [turns, setTurns] = useState<Turn[]>([]),
    [input, setInput] = useState("");
  const [busy, setBusy] = useState(false),
    [showCart, open] = useState(false),
    [error, setError] = useState("");
  const end = useRef<HTMLDivElement>(null);
  const refresh = async () => {
    const [c, o] = await Promise.all([
      tool<Cart>("view_cart"),
      tool<{ orders: Order[] }>("order_history"),
    ]);
    setCart(c);
    setOrders(o.orders);
  };
  useEffect(() => {
    refresh().catch((e) => setError(fail(e)));
  }, [profile]);
  const active = orders
    .filter((o) => !terminal(o.status))
    .map((o) => o.order_id)
    .join(",");
  useEffect(() => {
    if (!active) return;
    const streams = active.split(",").map((id) => {
      const source = new EventSource("/api/orders/" + id + "/events");
      source.addEventListener("order", (event) => {
        const data: Order = JSON.parse(event.data);
        setOrders((prev) => prev.map((o) => (o.order_id === id ? data : o)));
        if (terminal(data.status)) source.close();
      });
      source.addEventListener("failure", () => {
        source.close();
        setError("Order tracking stopped. Refresh to reconnect.");
      });
      return source;
    });
    return () => streams.forEach((s) => s.close());
  }, [active]);
  useEffect(() => {
    end.current?.scrollIntoView({ block: "nearest" });
  }, [turns]);
  async function act(job: () => Promise<void>) {
    if (busy) return;
    setBusy(true);
    setError("");
    try {
      await job();
    } catch (e) {
      setError(fail(e));
    } finally {
      setBusy(false);
    }
  }
  function change(name: string, args: object) {
    act(async () => {
      await tool(name, args);
      if (name !== "cancel_order")
        setTurns((current) => current.map((t) => ({ ...t, kind: undefined })));
      await refresh();
      if (name === "add_to_cart" && innerWidth < 850) open(true);
    });
  }
  function send(text: string) {
    if (!text.trim() || busy) return;
    go("/");
    setInput("");
    open(false);
    const update = (turn: Turn) => setTurns((t) => [...t.slice(0, -1), turn]);
    act(async () => {
      const turn = { user: text, tools: [] as string[] };
      setTurns((t) => [...t, turn]);
      try {
        const reply = await chat(text, (name) => {
          turn.tools = [...turn.tools, name];
          update({ ...turn });
        });
        const preview =
          reply.kind === "preview" ? (reply.data as Cart) : undefined;
        update({ ...turn, answer: reply.message, kind: reply.kind, preview });
      } catch (e) {
        update({ ...turn, answer: fail(e) });
      }
      await refresh();
    });
  }
  const last = turns.at(-1);
  const count = cart.items.reduce((n, x) => n + x.quantity, 0);
  const prompts = [
    "Spicy veg under ₹300",
    "Something mild under ₹400",
    "Dessert under ₹200",
  ];
  return (
    <>
      <header>
        <div className="wrap flex items-center justify-between gap-4">
          <Logo />
          <nav>
            <NavLink to="/">
              <Sparkles /> Genie
            </NavLink>
            <NavLink to="/browse">
              <Utensils /> Browse
            </NavLink>
            <NavLink to="/orders">
              <History /> Orders
            </NavLink>
            <NavLink to="/profile">
              <UserRound /> Profile
            </NavLink>
          </nav>
          <button className="location" onClick={() => go("/profile")}>
            <MapPin size={17} />
            {profile.city}
          </button>
          <button
            aria-label="Open cart"
            className="mobilebag"
            onClick={() => open(true)}
          >
            <ShoppingBag size={18} />
            {count}
          </button>
        </div>
      </header>
      {error && (
        <div role="alert" className="wrap notice">
          {error}
          <button onClick={() => setError("")} aria-label="Dismiss">
            <X />
          </button>
        </div>
      )}
      <main className="wrap layout">
        <div>
          {orders
            .filter((o) => !terminal(o.status))
            .map((o) => (
              <button
                key={o.order_id}
                className="tracking"
                onClick={() => go("/orders")}
              >
                <Clock3 size={16} />
                {o.restaurant} · {label(o.status)} · simulated
              </button>
            ))}
          <Routes>
            <Route
              path="/browse"
              element={
                <Browse add={(dish_id) => change("add_to_cart", { dish_id })} />
              }
            />
            <Route
              path="/orders"
              element={
                <section className="panel">
                  <h2>Orders</h2>
                  <small>
                    Delivery is simulated. Cancel before preparation starts.
                  </small>
                  {!orders.length && <p className="mt-5">No orders yet.</p>}
                  {orders.map((o) => (
                    <OrderCard
                      key={o.order_id}
                      order={o}
                      cancel={(order_id) =>
                        change("cancel_order", { order_id })
                      }
                    />
                  ))}
                </section>
              }
            />
            <Route
              path="/profile"
              element={
                <section className="panel">
                  <ProfileForm
                    profile={profile}
                    options={options}
                    save={(p) => {
                      setTurns([]);
                      save(p);
                      go("/");
                    }}
                  />
                  <button
                    className="link mt-6"
                    onClick={() =>
                      act(async () => {
                        await api("logout", {});
                        save(null);
                        go("/");
                      })
                    }
                  >
                    <LogOut size={16} /> Sign out
                  </button>
                </section>
              }
            />
            <Route
              path="*"
              element={
                <section className="chat panel">
                  <div className="chatTitle">
                    <Sparkles size={20} /> Genie{" "}
                    <small>Ordering assistant</small>
                  </div>
                  <div className="feed" aria-live="polite">
                    {!turns.length && (
                      <div className="intro">
                        <div className="mark">
                          <Soup size={42} />
                        </div>
                        <h1>
                          What are you
                          <br />
                          <em>craving today?</em>
                        </h1>
                        <p>
                          Tell me a dish, a budget or a delivery time.
                          <br />
                          I’ll check the menu against your preferences.
                        </p>
                        <div className="prompts">
                          {prompts.map((s) => (
                            <button key={s} onClick={() => send(s)}>
                              {s}
                            </button>
                          ))}
                        </div>
                      </div>
                    )}
                    {turns.map((t, i) => (
                      <div key={i}>
                        <div className="bubble user">{t.user}</div>
                        {!!t.tools?.length && (
                          <div className="trace">
                            {t.tools.map((s, k) => (
                              <small key={k}>{label(s)}</small>
                            ))}
                          </div>
                        )}
                        {t.preview && (
                          <div className="receipt">
                            <b>{t.preview.items[0].dish.restaurant}</b>
                            {t.preview.items.map(({ dish, quantity }) => (
                              <div key={dish.id} className="line">
                                <div>
                                  <strong>
                                    {quantity} × {dish.name}
                                  </strong>
                                  {stat(dish)}
                                </div>
                                <b>{money(quantity * dish.price)}</b>
                              </div>
                            ))}
                            <small>
                              Menu declarations only. Kitchen cross-contact is
                              unknown.
                            </small>
                          </div>
                        )}
                        <div className="bubble">{t.answer || "Checking…"}</div>
                      </div>
                    ))}
                    {["preview", "extra"].includes(last?.kind || "") && (
                      <div className="flex gap-2">
                        <button
                          className="primary"
                          disabled={busy}
                          onClick={() => send("yes")}
                        >
                          {last?.kind === "extra"
                            ? "Yes, confirm again"
                            : "Yes, place order"}
                        </button>
                        <button
                          className="secondary"
                          disabled={busy}
                          onClick={() => send("no")}
                        >
                          No
                        </button>
                      </div>
                    )}
                    <div ref={end} />
                  </div>
                  <form
                    className="compose"
                    onSubmit={(e) => {
                      e.preventDefault();
                      send(input);
                    }}
                  >
                    <input
                      aria-label="Chat with Genie"
                      placeholder="Ask Genie in English or Hinglish…"
                      value={input}
                      maxLength={500}
                      onChange={(e) => setInput(e.target.value)}
                    />
                    <button aria-label="Send" disabled={busy || !input.trim()}>
                      <ArrowUp />
                    </button>
                  </form>
                </section>
              }
            />
          </Routes>
        </div>
        {showCart && (
          <button
            aria-label="Dismiss cart"
            className="scrim"
            onClick={() => open(false)}
          />
        )}
        <aside className={showCart ? "shown" : ""}>
          <section className="panel">
            <div className="flex justify-between items-center">
              <h3>
                <ShoppingBag size={20} /> Your cart · {count}
              </h3>
              <button
                className="mobilebag"
                aria-label="Close cart"
                onClick={() => open(false)}
              >
                <X />
              </button>
            </div>
            {!count ? (
              <div className="empty">
                <ShoppingBag size={34} />
                <b>Ready when you are</b>
                <small>Choose a dish or ask Genie.</small>
                <button
                  className="link"
                  onClick={() => {
                    go("/browse");
                    open(false);
                  }}
                >
                  Browse restaurants
                </button>
              </div>
            ) : (
              <>
                <small className="mt-4">{cart.items[0].dish.restaurant}</small>
                {cart.items.map(({ dish: d, quantity: q }) => (
                  <article key={d.id}>
                    <div>
                      <b>{d.name}</b>
                      {stat(d)}
                      <div className="step">
                        <button
                          aria-label="Decrease"
                          disabled={busy}
                          onClick={() =>
                            q === 1
                              ? change("remove_from_cart", { dish_id: d.id })
                              : change("update_cart_item", {
                                  dish_id: d.id,
                                  quantity: q - 1,
                                })
                          }
                        >
                          <Minus />
                        </button>
                        {q}
                        <button
                          aria-label="Increase"
                          disabled={busy}
                          onClick={() =>
                            change("update_cart_item", {
                              dish_id: d.id,
                              quantity: q + 1,
                            })
                          }
                        >
                          <Plus />
                        </button>
                      </div>
                    </div>
                    <b>{money(d.price * q)}</b>
                  </article>
                ))}
                <div className="flex justify-between my-4">
                  <b>Total · {cart.eta_minutes} min</b>
                  <b>{money(cart.total)}</b>
                </div>
                <button
                  className="primary w-full"
                  disabled={busy}
                  onClick={() => send("preview")}
                >
                  Review order
                </button>
                <button
                  className="link mt-3 mx-auto"
                  disabled={busy}
                  onClick={() => change("clear_cart", {})}
                >
                  Clear cart
                </button>
              </>
            )}
          </section>
          <section className="panel prefs">
            <h3>
              <ShieldCheck size={20} /> Saved preferences
            </h3>
            <p>
              {diets[profile.diet]} ·{" "}
              {profile.budget
                ? money(profile.budget) + " max"
                : "No budget set"}
            </p>
            <small>
              {profile.allergens.length
                ? "Exclude " + profile.allergens.join(", ")
                : "No allergens selected"}
            </small>
            <small>
              Checks use menu labels. Kitchen cross-contact is unknown.
            </small>
            <button
              className="link"
              onClick={() => {
                go("/profile");
                open(false);
              }}
            >
              Edit profile
            </button>
          </section>
        </aside>
      </main>
    </>
  );
}

function App() {
  const [profile, save] = useState<Profile | null>(null),
    [options, setOptions] = useState<Options>(),
    [error, setError] = useState("");
  useEffect(() => {
    Promise.all([
      api<Options>("options"),
      api<Profile>("profile").catch((e) => {
        if (e.message === "Sign in required.") return null;
        throw e;
      }),
    ])
      .then(([o, p]) => {
        save(p);
        setOptions(o);
      })
      .catch((e) => setError(fail(e)));
  }, []);
  if (!options) return <div className="p-8">{error || "Opening Twiggy…"}</div>;
  return profile ? (
    <Workspace profile={profile} options={options} save={save} />
  ) : (
    <main className="welcome">
      <section className="cover">
        <Logo />
        <div>
          <span>TWIGGY GENIE</span>
          <h1>
            Good food.
            <br />
            <em>Your rules.</em>
          </h1>
          <p>
            Find something you’ll love, within your budget and dietary
            preferences.
          </p>
        </div>
        <div className="art">
          <Soup strokeWidth={1.25} />
          <Sparkles />
        </div>
      </section>
      <section className="entry">
        <ProfileForm options={options} save={save} />
      </section>
    </main>
  );
}
createRoot(document.getElementById("root")!).render(
  <HashRouter>
    <App />
  </HashRouter>,
);
