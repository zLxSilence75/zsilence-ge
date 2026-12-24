package com.zsilencege;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.Setter;

/**
 * The connection with zsilence.com: links this plugin with a short code, sends the offers and keeps their alerts in step.
 * Everything runs on one thread (the client thread in the game).
 */
@RequiredArgsConstructor
class SiteLink
{
	static final int BATCH = 200;
	private static final long POLL_CODE = 5_000;
	private static final long POLL_WEBSITE = 300_000;
	/** While the panel is open. */
	private static final long POLL_WATCHING = 60_000;
	/** With the panel open, for a while after opening it or after something changes on the website: that is when more changes are likely. */
	private static final long POLL_LIVELY = 20_000;
	private static final long LIVELY = 180_000;
	/** Between the steps of an offer that fills little by little. The first one and anything else are sent at once. */
	private static final long POLL_FILLING = 20_000;
	private static final long RETRY = 60_000;
	/** While a switched alert travels, an answer that left the website earlier must not undo it. */
	private static final long ALERT_GRACE = 10_000;
	/** How the website is told that a cost has been removed. */
	private static final double NO_COST = -1;
	private static final int OK = 200;
	private static final int NOT_FOUND = 404;

	/** What is remembered between sessions. */
	interface Settings
	{
		String key();

		/** Empty when not connected. Changes every time a new connection is made. */
		String linked();

		void save(String key, String linked);
	}

	enum Problem
	{
		NONE,
		/** zsilence.com does not answer. It is tried again on its own. */
		NO_CONNECTION,
		CODE_EXPIRED,
		/** The connection was removed from the website. */
		DISCONNECTED
	}

	private final SiteApi api;
	private final Gson gson;
	private final Settings settings;
	/** Where answers from the network are handled. */
	private final Executor thread;
	private final Consumer<String> browser;
	/** Something to show has changed. */
	private final Runnable changed;
	/** The offers have changed and must be written to disk. */
	private final Runnable save;

	@Setter
	private OfferTracker tracker;
	/** What changes on the website is wanted sooner. */
	private boolean watching;
	private long livelyUntil;
	private String code;
	private long codeExpires;
	private long nextPoll;
	private long nextSync;
	private long lastSync;
	/** When offers were last sent, not just asked about. */
	private long lastSent;
	private boolean sending;
	private boolean asking;
	/** The last code was used by another device. */
	private boolean added;
	private Problem problem = Problem.NONE;

	void setWatching(boolean on, long now)
	{
		if (on && !watching)
		{
			livelyUntil = now + LIVELY;
		}
		watching = on;
	}

	boolean isLinked()
	{
		return !settings.linked().isEmpty();
	}

	/** The code to type on the website, or null. */
	String code()
	{
		return code;
	}

	boolean deviceAdded()
	{
		return added;
	}

	Problem problem()
	{
		return problem;
	}

	/** Asks for a code. When already connected, it is to add another device: nothing gets disconnected. */
	void connect()
	{
		if (asking)
		{
			return;
		}
		asking = true;
		String key = settings.key();
		if (!key.matches("[\\w-]{43}"))
		{
			byte[] random = new byte[32];
			new SecureRandom().nextBytes(random);
			key = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
			settings.save(key, "");
		}
		api.requestCode(key, (status, json) -> thread.execute(() ->
		{
			asking = false;
			if (status != OK || !json.has("codigo"))
			{
				problem = Problem.NO_CONNECTION;
			}
			else
			{
				problem = Problem.NONE;
				code = json.get("codigo").getAsString();
				codeExpires = System.currentTimeMillis() + json.get("dura").getAsLong() * 1000;
				nextPoll = 0;
				added = false;
				if (!isLinked())
				{
					openCodePage();
				}
			}
			changed.run();
		}));
	}

	void openCodePage()
	{
		if (code != null)
		{
			browser.accept(api.site + "/operaciones/plugin#" + code);
		}
	}

	void cancelCode()
	{
		code = null;
		changed.run();
	}

	void disconnect()
	{
		api.disconnect(settings.key(), (status, json) -> { });
		settings.save("", "");
		code = null;
		added = false;
		problem = Problem.NONE;
		changed.run();
	}

	/** Called every few seconds. */
	void tick(long now)
	{
		if (code != null && now >= codeExpires)
		{
			code = null;
			problem = isLinked() ? problem : Problem.CODE_EXPIRED;
			changed.run();
		}
		if (code != null && now >= nextPoll)
		{
			nextPoll = now + POLL_CODE;
			askIfLinked(settings.key());
		}
		if (isLinked() && tracker != null && !sending && now >= nextSync)
		{
			sync(now);
		}
	}

	private void askIfLinked(String key)
	{
		api.isLinked(key, (status, json) -> thread.execute(() ->
		{
			if (code == null || status != OK || !json.has("enlazado") || !json.get("enlazado").getAsBoolean())
			{
				return;
			}
			if (isLinked())
			{
				if (json.has("codigo") && !json.get("codigo").getAsBoolean())
				{
					code = null;
					added = true;
					changed.run();
				}
				return;
			}
			code = null;
			problem = Problem.NONE;
			nextSync = 0;
			settings.save(key, String.valueOf(System.currentTimeMillis()));
			changed.run();
			tick(System.currentTimeMillis());
		}));
	}

	private void sync(long now)
	{
		OfferTracker t = tracker;
		String link = settings.linked();
		if (!link.equals(t.sentTo))
		{
			t.sentTo = link;
			t.markAllDirty();
			lastSent = 0;
		}
		List<Offer> batch = t.all().stream().filter(o -> o.dirty).limit(BATCH).collect(Collectors.toList());
		long wait = batch.stream().anyMatch(SiteLink::isUrgent) ? 0
			: !batch.isEmpty() ? POLL_FILLING
			: !watching ? POLL_WEBSITE
			: now < livelyUntil ? POLL_LIVELY : POLL_WATCHING;
		if (now - (batch.isEmpty() ? lastSync : lastSent) < wait)
		{
			return;
		}
		if (!batch.isEmpty())
		{
			lastSent = now;
		}
		JsonArray offers = new JsonArray();
		Map<Offer, Offer> sent = new HashMap<>();
		for (Offer o : batch)
		{
			o.known = true;
			sent.put(o, o.copy());
			JsonObject j = gson.toJsonTree(o).getAsJsonObject();
			j.remove("localDirty");
			j.remove("localKnown");
			j.remove("localLate");
			j.remove("localChoice");
			j.remove("coste");
			j.remove("fuera");
			j.remove("para");
			j.remove("da");
			j.remove("ta");
			if (o.choiceDirty && o.isBuy())
			{
				j.addProperty("para", o.purpose);
				if (o.alchedFor != null)
				{
					j.addProperty("da", o.alchedFor);
					j.addProperty("ta", o.alchedAt);
				}
			}
			else if (o.choiceDirty)
			{
				j.addProperty("coste", o.cost == null ? NO_COST : o.cost);
				j.addProperty("fuera", o.excluded);
			}
			offers.add(j);
		}
		if (!batch.isEmpty())
		{
			// Written first: if the game closes now, the same offer is not sent again under another identifier.
			save.run();
		}
		sending = true;
		lastSync = now;
		api.sendOffers(settings.key(), offers, t.seen, (status, json) -> thread.execute(() -> answered(t, link, sent, status, json)));
	}

	/** New or finished offers, and what the player chooses. The rest are only a few more units. */
	private static boolean isUrgent(Offer o)
	{
		return !o.known || o.isFinished() || o.choiceDirty;
	}

	private void answered(OfferTracker t, String link, Map<Offer, Offer> sent, int status, JsonObject json)
	{
		sending = false;
		if (!link.equals(settings.linked()))
		{
			return;
		}
		if (status == NOT_FOUND && json.has("error"))
		{
			settings.save(settings.key(), "");
			problem = Problem.DISCONNECTED;
			changed.run();
			return;
		}
		if (status != OK)
		{
			nextSync = System.currentTimeMillis() + RETRY;
			lastSync = 0;
			setProblem(Problem.NO_CONNECTION);
			return;
		}

		sent.forEach((offer, copy) ->
		{
			if (offer.filled == copy.filled && offer.finished == copy.finished && offer.price == copy.price && offer.total == copy.total)
			{
				offer.dirty = false;
			}
			if (copy.choiceDirty && offer.excluded == copy.excluded && Objects.equals(offer.cost, copy.cost)
				&& offer.purpose == copy.purpose && Objects.equals(offer.alchedFor, copy.alchedFor) && Objects.equals(offer.alchedAt, copy.alchedAt))
			{
				offer.choiceDirty = false;
			}
			offer.dirty |= offer.choiceDirty;
		});
		t.tidy();
		long before = t.seen;
		boolean news = readAlerts(t, json) | readChoices(t, json);
		if (!sent.isEmpty() || news || t.seen != before)
		{
			save.run();
		}
		if (news)
		{
			livelyUntil = System.currentTimeMillis() + LIVELY;
			changed.run();
		}
		setProblem(Problem.NONE);
	}

	/** An alert may have been switched on the website. */
	private boolean readAlerts(OfferTracker t, JsonObject json)
	{
		if (!json.has("av") || !json.get("av").isJsonObject())
		{
			return false;
		}
		boolean any = false;
		long now = System.currentTimeMillis();
		for (Map.Entry<String, JsonElement> e : json.getAsJsonObject("av").entrySet())
		{
			Offer o = t.find(e.getKey());
			int alert = e.getValue().getAsInt();
			if (o != null && !o.isFinished() && o.alert != alert && now - o.alertChanged > ALERT_GRACE)
			{
				o.alert = alert;
				any = true;
			}
		}
		return any;
	}

	/** What a sale cost, whether it counts or what a buy is for may have been changed on the website. */
	private static boolean readChoices(OfferTracker t, JsonObject json)
	{
		if (!json.has("n") || !json.has("ventas") || !json.get("ventas").isJsonArray())
		{
			return false;
		}
		t.seen = json.get("n").getAsLong();
		JsonArray buys = json.has("compras") && json.get("compras").isJsonArray() ? json.getAsJsonArray("compras") : new JsonArray();
		if (json.getAsJsonArray("ventas").size() + buys.size() == 0)
		{
			return false;
		}
		Map<String, Offer> offers = new HashMap<>();
		t.all().forEach(o -> offers.put(o.uid, o));
		boolean any = false;
		for (JsonElement e : json.getAsJsonArray("ventas"))
		{
			JsonObject x = e.getAsJsonObject();
			Offer o = offers.get(x.get("u").getAsString());
			// What was just typed here is newer.
			if (o == null || o.isBuy() || o.choiceDirty)
			{
				continue;
			}
			Double cost = x.get("coste").isJsonNull() ? null : (Double) x.get("coste").getAsDouble();
			int excluded = x.get("fuera").getAsInt();
			if (!Objects.equals(o.cost, cost) || o.excluded != excluded)
			{
				o.cost = cost;
				o.excluded = excluded;
				any = true;
			}
		}
		for (JsonElement e : buys)
		{
			JsonObject x = e.getAsJsonObject();
			Offer o = offers.get(x.get("u").getAsString());
			if (o == null || !o.isBuy() || o.choiceDirty)
			{
				continue;
			}
			int purpose = x.get("para").getAsInt();
			Double gave = x.get("da").isJsonNull() ? null : (Double) x.get("da").getAsDouble();
			Long when = x.get("ta").isJsonNull() ? null : (Long) x.get("ta").getAsLong();
			if (o.purpose != purpose || !Objects.equals(o.alchedFor, gave) || !Objects.equals(o.alchedAt, when))
			{
				o.purpose = purpose;
				o.alchedFor = gave;
				o.alchedAt = when;
				any = true;
			}
		}
		return any;
	}

	private void setProblem(Problem p)
	{
		if (problem != p)
		{
			problem = p;
			changed.run();
		}
	}

	/** What each unit of a sale cost, or null to forget it. */
	void setCost(String uid, Double cost)
	{
		choose(uid, o -> o.cost = cost);
	}

	void setExcluded(String uid, boolean on)
	{
		choose(uid, o -> o.excluded = on ? 1 : 0);
	}

	/**
	 * What some buys are for.
	 *
	 * @param alchedFor coins each unit gave, runes already taken off, if it has been alched. Null if not
	 */
	void setPurpose(Collection<String> uids, int purpose, Double alchedFor)
	{
		Long when = alchedFor == null ? null : (Long) System.currentTimeMillis();
		change(uids, true, o ->
		{
			o.purpose = purpose;
			o.alchedFor = alchedFor;
			o.alchedAt = when;
		});
	}

	private void choose(String uid, Consumer<Offer> change)
	{
		change(Collections.singleton(uid), false, change);
	}

	private void change(Collection<String> uids, boolean buys, Consumer<Offer> change)
	{
		boolean any = false;
		for (String uid : uids)
		{
			Offer o = tracker == null ? null : tracker.find(uid);
			if (o != null && o.isBuy() == buys)
			{
				change.accept(o);
				o.choiceDirty = o.dirty = true;
				any = true;
			}
		}
		if (any)
		{
			save.run();
			changed.run();
		}
	}

	void setAlert(String uid, boolean on)
	{
		Offer o = tracker == null ? null : tracker.find(uid);
		if (o == null || o.isFinished())
		{
			return;
		}
		int before = o.alert;
		o.alert = on ? 1 : 0;
		o.alertChanged = System.currentTimeMillis();
		save.run();
		changed.run();
		// An offer the website does not know yet takes its alert with it when it is sent.
		if (!isLinked() || !o.known)
		{
			return;
		}
		api.setAlert(settings.key(), uid, on, (status, json) -> thread.execute(() ->
		{
			if (status == OK)
			{
				return;
			}
			o.alert = before;
			o.alertChanged = 0;
			save.run();
			if (status != NOT_FOUND)
			{
				problem = Problem.NO_CONNECTION;
			}
			changed.run();
		}));
	}
}
