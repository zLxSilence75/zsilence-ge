package com.zsilencege;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Pairs what was bought with what was sold (first in, first out), the same way zsilence.com does. Immutable. */
class Ledger
{
	static final long LIMIT_WINDOW = 4 * 3600_000L;

	/** Units bought at one price and sold at another, or turned into coins with High Alchemy. */
	static class Trade
	{
		int itemId;
		String name;
		int quantity;
		double buy;
		double sell;
		long time;
		/** The offer it was sold with. */
		String sale;
		/** The offer it was bought with, only for what has been alched: "sell" is then what each unit gave, without runes. */
		String alched;
		/** What it cost was typed by the player instead of seen by the plugin. */
		boolean typed;

		long tax()
		{
			return alched != null ? 0 : Calc.tax((long) sell, itemId) * quantity;
		}

		long profit()
		{
			return Math.round((sell - buy) * quantity) - tax();
		}
	}

	/** Sold, but it is not in the profit: either nobody knows what it cost or the player does not want it there. */
	static class Sale
	{
		String uid;
		int itemId;
		String name;
		int quantity;
		double sell;
		long time;

		long received()
		{
			return Math.round(sell * quantity) - Calc.tax((long) sell, itemId) * quantity;
		}
	}

	/** Bought and not sold yet. */
	static class Holding
	{
		int quantity;
		double cost;

		double average()
		{
			return quantity == 0 ? 0 : cost / quantity;
		}
	}

	/** What is left of an item, bought for the same thing. */
	static class Stack extends Holding
	{
		int itemId;
		String name;
		int purpose;
		/** The offers it was bought with. */
		final List<String> buys = new ArrayList<>();
	}

	private static class Lot
	{
		Offer offer;
		int quantity;
		double price;
	}

	final List<Trade> trades;
	/** What can be sold of each item: all but what the player keeps, unless that is all there is. */
	final Map<Integer, Holding> holdings;
	/** Everything bought that is still there, by item and purpose. */
	final List<Stack> stacks;
	/** Sales of things not bought with the plugin on, whose cost has to be asked. Oldest first. */
	final List<Sale> unknown;
	/** Sales the player has taken out of the profit. Oldest first. */
	final List<Sale> excluded;
	private final List<Offer> buys = new ArrayList<>();
	/** Units whose cost is known and what they cost, by sale. */
	private final Map<String, Holding> sold = new HashMap<>();

	Ledger(Collection<Offer> offers)
	{
		List<Offer> sorted = new ArrayList<>();
		for (Offer o : offers)
		{
			if (o.filled > 0)
			{
				sorted.add(o);
				if (o.isBuy())
				{
					buys.add(o);
				}
			}
		}
		sorted.sort(Comparator.comparingLong(Ledger::time));
		buys.sort(Comparator.comparingLong(Ledger::time));

		Map<Integer, Deque<Lot>> stock = new LinkedHashMap<>();
		List<Trade> done = new ArrayList<>();
		List<Sale> without = new ArrayList<>();
		List<Sale> out = new ArrayList<>();
		for (Offer o : sorted)
		{
			Deque<Lot> lots = stock.computeIfAbsent(o.itemId, k -> new ArrayDeque<>());
			if (o.isBuy())
			{
				Lot lot = new Lot();
				lot.offer = o;
				lot.quantity = o.filled;
				lot.price = o.average();
				lots.add(lot);
				continue;
			}
			int left = o.filled;
			for (Lot lot = next(lots, o); left > 0 && lot != null; lot = next(lots, o))
			{
				int quantity = Math.min(left, lot.quantity);
				if (o.excluded == 0)
				{
					done.add(trade(o, quantity, lot.price));
				}
				left -= quantity;
				lot.quantity -= quantity;
				if (lot.quantity == 0)
				{
					lots.remove(lot);
				}
			}
			if (o.excluded == 1)
			{
				out.add(sale(o, o.filled));
			}
			else if (left > 0 && o.cost != null)
			{
				Trade t = trade(o, left, o.cost);
				t.typed = true;
				done.add(t);
			}
			else if (left > 0)
			{
				without.add(sale(o, left));
			}
		}

		for (Trade t : done)
		{
			Holding h = sold.computeIfAbsent(t.sale, k -> new Holding());
			h.quantity += t.quantity;
			h.cost += t.quantity * t.buy;
		}

		Map<Integer, Holding> rest = new HashMap<>();
		Map<String, Stack> left = new LinkedHashMap<>();
		for (Deque<Lot> lots : stock.values())
		{
			for (Lot l : lots)
			{
				Offer o = l.offer;
				if (o.alchedFor != null)
				{
					Trade t = trade(o, l.quantity, l.price);
					t.sell = o.alchedFor;
					t.time = o.alchedAt;
					t.alched = o.uid;
					t.sale = null;
					done.add(t);
					continue;
				}
				Stack s = left.computeIfAbsent(o.itemId + ":" + o.purpose, k -> new Stack());
				s.itemId = o.itemId;
				s.name = o.name;
				s.purpose = o.purpose;
				s.buys.add(o.uid);
				s.quantity += l.quantity;
				s.cost += l.quantity * l.price;
			}
		}
		done.sort(Comparator.comparingLong(t -> t.time));
		for (Stack s : left.values())
		{
			if (s.purpose == Offer.KEEP)
			{
				continue;
			}
			Holding h = rest.computeIfAbsent(s.itemId, k -> new Holding());
			h.quantity += s.quantity;
			h.cost += s.cost;
		}
		left.values().stream().filter(s -> s.purpose == Offer.KEEP).forEach(s -> rest.putIfAbsent(s.itemId, s));
		stacks = Collections.unmodifiableList(new ArrayList<>(left.values()));
		trades = Collections.unmodifiableList(done);
		holdings = Collections.unmodifiableMap(rest);
		unknown = Collections.unmodifiableList(without);
		excluded = Collections.unmodifiableList(out);
	}

	private Ledger(List<Trade> trades, Ledger mine)
	{
		this.trades = trades;
		holdings = mine.holdings;
		stacks = mine.stacks;
		unknown = mine.unknown;
		excluded = mine.excluded;
	}

	/** What a sale uses up: first what was bought to resell, then what was for alching and at last what was to be kept. Null if there is nothing. */
	private static Lot next(Deque<Lot> lots, Offer sale)
	{
		Lot best = null;
		for (Lot l : lots)
		{
			boolean gone = l.offer.alchedFor != null && l.offer.alchedAt <= time(sale);
			if (!gone && (best == null || l.offer.purpose < best.offer.purpose))
			{
				best = l;
			}
		}
		return best;
	}

	/** The profit of this character plus that of the others. What one bought is never paired with what another sold. */
	static Ledger together(Ledger mine, Collection<Offer> others)
	{
		List<Trade> trades = new ArrayList<>(mine.trades);
		Map<String, List<Offer>> byCharacter = new HashMap<>();
		others.forEach(o -> byCharacter.computeIfAbsent(String.valueOf(o.character), k -> new ArrayList<>()).add(o));
		byCharacter.values().forEach(l -> trades.addAll(new Ledger(l).trades));
		trades.sort(Comparator.comparingLong(t -> t.time));
		return new Ledger(trades, mine);
	}

	private static Trade trade(Offer o, int quantity, double cost)
	{
		Trade t = new Trade();
		t.itemId = o.itemId;
		t.name = o.name;
		t.quantity = quantity;
		t.buy = cost;
		t.sell = o.average();
		t.time = time(o);
		t.sale = o.uid;
		return t;
	}

	private static Sale sale(Offer o, int quantity)
	{
		Sale s = new Sale();
		s.uid = o.uid;
		s.itemId = o.itemId;
		s.name = o.name;
		s.quantity = quantity;
		s.sell = o.average();
		s.time = time(o);
		return s;
	}

	/** What each unit of a sell offer cost: what was paid with the plugin on or else what the player says. Null if unknown. */
	Double costOf(Offer o)
	{
		Holding before = sold.getOrDefault(o.uid, new Holding());
		int left = o.total - o.filled;
		Holding stock = holdings.get(o.itemId);
		Double each = stock != null ? (Double) stock.average() : o.cost;
		if (o.isFinished() || left == 0)
		{
			return before.quantity == o.filled && o.filled > 0 ? (Double) before.average() : null;
		}
		return each == null || before.quantity < o.filled ? null : (Double) ((before.cost + each * left) / o.total);
	}

	private static long time(Offer o)
	{
		return o.isBuy() && o.firstFill != null ? o.firstFill : o.updated;
	}

	/** Units already used of an item's 4-hour buy limit. The count starts with the first buy and resets 4 hours later. */
	int limitUsed(int itemId, long now)
	{
		return (int) limit(itemId, now)[0];
	}

	/** Milliseconds until the buy limit of an item resets, 0 if it is untouched. */
	long limitResetsIn(int itemId, long now)
	{
		return limit(itemId, now)[1];
	}

	/** Units used and milliseconds left. */
	private long[] limit(int itemId, long now)
	{
		long start = Long.MIN_VALUE;
		int used = 0;
		for (Offer o : buys)
		{
			if (o.itemId != itemId)
			{
				continue;
			}
			if (start == Long.MIN_VALUE || time(o) >= start + LIMIT_WINDOW)
			{
				start = time(o);
				used = 0;
			}
			used += o.filled;
		}
		return start != Long.MIN_VALUE && now < start + LIMIT_WINDOW ? new long[]{used, start + LIMIT_WINDOW - now} : new long[]{0, 0};
	}
}
