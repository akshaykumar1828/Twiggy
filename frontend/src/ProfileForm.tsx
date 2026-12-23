import { useState } from "react";
import { LocateFixed, ArrowRight, Check } from "lucide-react";
import { api, fail, Options, Profile } from "./api";

export const diets: Record<string, string> = {
  veg: "Vegetarian",
  jain: "Jain",
  eggetarian: "Eggetarian",
  nonveg: "Non-vegetarian",
};

export function ProfileForm({
  profile,
  options,
  save,
}: {
  profile?: Profile;
  options: Options;
  save: (p: Profile) => void;
}) {
  const [signup, setSignup] = useState(false);
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const [coords, setCoords] = useState([
    String(profile?.lat ?? ""),
    String(profile?.lng ?? ""),
  ]);
  function locate() {
    setError("");
    if (!navigator.geolocation) {
      setError("Enter your coordinates below.");
      return;
    }
    navigator.geolocation.getCurrentPosition(
      (p) =>
        setCoords([
          p.coords.latitude.toFixed(5),
          p.coords.longitude.toFixed(5),
        ]),
      () => setError("Location unavailable. Enter coordinates manually."),
      { timeout: 10000 },
    );
  }
  async function submit(e: React.FormEvent<HTMLFormElement>) {
    e.preventDefault();
    setBusy(true);
    setError("");
    const data = new FormData(e.currentTarget);
    const values = Object.fromEntries(data);
    const details = {
      ...values,
      lat: Number(coords[0]),
      lng: Number(coords[1]),
      budget: values.budget ? Number(values.budget) : null,
      allergens: data.getAll("allergens"),
    };
    const { email, password, ...preferences } = details as typeof details & {
      email?: string;
      password?: string;
    };
    try {
      save(
        profile
          ? await api<Profile>("profile", preferences, "PUT")
          : await api<Profile>(signup ? "signup" : "login", {
              email,
              password,
              profile: signup ? preferences : undefined,
            }),
      );
    } catch (e) {
      setError(fail(e));
    } finally {
      setBusy(false);
    }
  }
  const full = signup || profile;
  return (
    <form className="profile" onSubmit={submit}>
      <h2>
        {profile
          ? "Delivery & preferences"
          : signup
            ? "Create your account"
            : "Welcome back"}
      </h2>
      {!profile && (
        <div className="pair">
          <label>
            Email
            <input
              type="email"
              name="email"
              placeholder="you@example.com"
              required
              autoComplete="email"
            />
          </label>
          <label>
            Password
            <input
              type="password"
              name="password"
              placeholder={signup ? "10+ characters" : "Enter password"}
              minLength={signup ? 10 : 1}
              maxLength={72}
              autoComplete={signup ? "new-password" : "current-password"}
              required
            />
          </label>
        </div>
      )}
      {full && (
        <>
          <div className="pair">
            <label>
              City
              <select name="city" defaultValue={profile?.city}>
                {options.cities.map((c) => (
                  <option key={c}>{c}</option>
                ))}
              </select>
            </label>
            <label>
              Diet
              <select name="diet" defaultValue={profile?.diet || "veg"}>
                {options.diets.map((d) => (
                  <option key={d} value={d}>
                    {diets[d]}
                  </option>
                ))}
              </select>
            </label>
          </div>
          <label>
            Delivery address
            <input
              name="address"
              defaultValue={profile?.address}
              placeholder="Flat, street and area"
              maxLength={250}
              required
            />
          </label>
          <button className="link" type="button" onClick={locate}>
            <LocateFixed size={16} /> Use my location for ETA
          </button>
          <div className="pair">
            {["Latitude", "Longitude"].map((x, i) => (
              <label key={x}>
                {x}
                <input
                  required
                  type="number"
                  step="any"
                  min={i ? -180 : -90}
                  max={i ? 180 : 90}
                  value={coords[i]}
                  onChange={(e) =>
                    setCoords(
                      coords.map((c, j) => (j === i ? e.target.value : c)),
                    )
                  }
                />
              </label>
            ))}
          </div>
          <label>
            Order budget (₹)
            <input
              type="number"
              name="budget"
              min={1}
              max={1000000}
              defaultValue={profile?.budget || ""}
              placeholder="Optional"
            />
          </label>
          <fieldset>
            <legend>Allergens to exclude</legend>
            <div className="chips">
              {options.allergens.map((a) => (
                <label key={a}>
                  <input
                    type="checkbox"
                    name="allergens"
                    value={a}
                    defaultChecked={profile?.allergens.includes(a)}
                  />
                  <span>
                    <Check size={14} />
                    {a.replace("_", " ")}
                  </span>
                </label>
              ))}
            </div>
          </fieldset>
          {profile && (
            <small>
              Saving clears the active cart and any pending checkout.
            </small>
          )}
        </>
      )}
      {error && <p role="alert">{error}</p>}
      <button className="primary" disabled={busy}>
        {busy
          ? "Saving…"
          : profile
            ? "Save changes"
            : signup
              ? "Create account"
              : "Sign in"}
        <ArrowRight size={18} />
      </button>
      {!profile && (
        <button
          className="link mx-auto"
          type="button"
          onClick={() => {
            setSignup(!signup);
            setError("");
          }}
        >
          {signup
            ? "Already registered? Sign in"
            : "New to Twiggy? Create an account"}
        </button>
      )}
    </form>
  );
}
