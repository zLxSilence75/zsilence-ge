package com.zsilencege;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import net.runelite.api.GrandExchangeOfferState;

/**
 * Turns what each Grand Exchange slot shows into a list of offers, for one character.
 * Not thread safe: the plugin only uses it from the client thread.
 */
class OfferTracker
{
	static final int SLOTS = 8;
	static final int MAX_HISTORY = 5000;

	/** What is written to disk. */
	static class Saved
	{
		List<Offer> slots = new ArrayList<>();
		List<Offer> history = new ArrayList<>();
		String sentTo;
		long seen;
		int version;
	}

	/** Goes up when there is something new to read from the website, so that everything is read again. */
	private static final int VERSION = 1;

	final String character;
	/** Which connection with the website the offers have been sent to. */
	String sentTo;
	/** The last change of the website that has already been read. */
	long seen;
	private final Offer[] slots = new Offer[SLOTS];
	private final List<Offer> history = new ArrayList<>();

	OfferTracker(String character, Saved saved)
	{
		this.character = character;
		if (saved == null)
		{
			return;
		}
		sentTo = saved.sentTo;
		seen = saved.version < VERSION ? 0 : saved.seen;
		if (saved.slots != null)
		{
			for (int i = 0; i < SLOTS && i < saved.slots.size(); i++)
			{
				slots[i] = valid(saved.slots.get(i)) ? saved.slots.get(i) : null;
			}
		}
		if (saved.history != null)
		{
			saved.history.stream().filter(OfferTracker::valid).forEach(history::add);
		}
	}

	static boolean valid(Offer o)
	{
		return o != null && o.uid != null && o.name != null && o.itemId > 0 && o.total > 0 && o.filled >= 0 && o.filled <= o.total;
	}

	Saved save()
	{
		Saved s = new Saved();
		s.sentTo = sentTo;
		s.seen = seen;
		s.version = VERSION;
		for (Offer o : slots)
		{
			s.slots.add(o == null ? null : o.copy());
		}
		history.forEach(o -> s.history.add(o.copy()));
		return s;
	}

	Offer slot(int i)
	{
		return slots[i];
	}

	/** Every offer: the finished ones and those still in a slot. */
	List<Offer> all()
	{
		List<Offer> l = new ArrayList<>(history);
		Arrays.stream(slots).filter(o -> o != null).forEach(l::add);
		return l;
	}

	boolean hasLiveOffers()
	{
		return Arrays.stream(slots).anyMatch(o -> o != null && !o.isFinished());
	}

	/**
	 * Reads one slot.
	 *
	 * @param late  the offer may have changed while the plugin was not watching (just logged in)
	 * @param alert whether a new offer starts with its alert on
	 * @param purpose what a new buy offer is for
	 * @return true if something changed
	 */
	boolean update(int slot, GrandExchangeOfferState state, int itemId, String name, int total, long price, int filled, long coins, long now, boolean late, boolean alert, int purpose)
	{
		Offer cur = slots[slot];
		if (state == GrandExchangeOfferState.EMPTY || itemId <= 0 || total <= 0)
		{
			if (cur == null)
			{
				return false;
			}
			close(slot, now);
			return true;
		}

		boolean buy = state == GrandExchangeOfferState.BUYING || state == GrandExchangeOfferState.BOUGHT || state == GrandExchangeOfferState.CANCELLED_BUY;
		boolean done = (state != GrandExchangeOfferState.BUYING && state != GrandExchangeOfferState.SELLING) || filled >= total;
		boolean changed = false;

		if (cur != null && !isSame(cur, buy, done, itemId, total, price, filled, late))
		{
			close(slot, now);
			cur = null;
		}
		if (cur == null)
		{
			cur = new Offer();
			cur.uid = UUID.randomUUID().toString();
			cur.character = character;
			cur.itemId = itemId;
			cur.name = name;
			cur.buy = buy ? 1 : 0;
			cur.placed = cur.updated = now;
			cur.late = late;
			cur.alert = alert && !done ? 1 : 0;
			cur.purpose = buy ? purpose : Offer.RESELL;
			cur.choiceDirty = cur.hasChoice();
			slots[slot] = cur;
			changed = true;
		}
		if (cur.price != price || cur.total != total)
		{
			cur.price = price;
			cur.total = total;
			changed = true;
		}
		if (filled > cur.filled)
		{
			cur.filled = filled;
			cur.coins = coins > 0 ? coins : filled * price;
			cur.updated = now;
			if (cur.firstFill == null)
			{
				cur.firstFill = now;
			}
			changed = true;
		}
		if (done && !cur.isFinished())
		{
			cur.finished = 1;
			cur.updated = now;
			changed = true;
		}
		cur.dirty |= changed;
		return changed;
	}

	private static boolean isSame(Offer cur, boolean buy, boolean done, int itemId, int total, long price, int filled, boolean late)
	{
		if (cur.itemId != itemId || cur.isBuy() != buy || filled < cur.filled || (cur.isFinished() && !done))
		{
			return false;
		}
		// While we are watching, a slot cannot hold another offer without being empty first: a new price is the same offer, modified.
		return (cur.total == total && cur.price == price) || (!late && !cur.isFinished());
	}

	private void close(int slot, long now)
	{
		Offer o = slots[slot];
		slots[slot] = null;
		if (!o.isFinished())
		{
			o.finished = 1;
			o.updated = now;
			o.dirty = true;
		}
		history.add(o);
		tidy();
	}

	/** Adds a finished offer the plugin did not see, taken from the history of the Grand Exchange. */
	void add(GeHistory.Entry e, String name)
	{
		Offer o = new Offer();
		o.uid = UUID.randomUUID().toString();
		o.character = character;
		o.itemId = e.itemId;
		o.name = name;
		o.buy = e.buy ? 1 : 0;
		o.total = o.filled = e.quantity;
		o.coins = e.coins;
		o.price = Math.max(1, Math.round((double) e.coins / e.quantity));
		o.placed = o.updated = o.firstFill = e.time;
		o.finished = 1;
		o.late = true;
		o.dirty = true;
		history.add(o);
		tidy();
	}

	/** Forgets cancelled offers that never exchanged anything, and the oldest ones when there are too many. */
	void tidy()
	{
		history.removeIf(o -> o.filled == 0 && (!o.dirty || !o.known));
		if (history.size() > MAX_HISTORY)
		{
			history.subList(0, history.size() - MAX_HISTORY).clear();
		}
	}

	/** After connecting with the website, everything has to be sent again. The website ignores what it already has. */
	void markAllDirty()
	{
		seen = 0;
		for (Offer o : all())
		{
			o.dirty = true;
			o.choiceDirty = o.hasChoice();
		}
	}

	Offer find(String uid)
	{
		return all().stream().filter(o -> o.uid.equals(uid)).findFirst().orElse(null);
	}
}
