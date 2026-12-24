package com.zsilencege;

import com.google.common.collect.ImmutableSet;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/** The maths, with the same rules as zsilence.com so both always show the same numbers. No network, no interface. */
final class Calc
{
	/** Items that pay no tax when sold (OSRS Wiki, Grand Exchange, exempt from tax). */
	private static final Set<Integer> NO_TAX = ImmutableSet.of(
		233, 315, 329, 347, 351, 355, 361, 365, 379, 558, 806, 807, 808, 882, 884, 886, 952, 1733, 1735, 1755, 1785, 1891,
		2140, 2142, 2309, 2327, 2347, 2552, 3008, 3010, 3012, 3014, 3853, 5325, 5329, 5331, 5341, 5343, 8007, 8008, 8009,
		8010, 8011, 8013, 8794, 13190, 28790, 28824);
	static final int BOND = 13190;
	static final int NATURE_RUNE = 561;
	/** One cast every 3 seconds. */
	private static final int CASTS_PER_HOUR = 1200;
	/** With less profit than this, the price moves a little and the flip already loses. */
	private static final double MIN_RETURN = 0.01;
	/** Magic level needed for High Alchemy. */
	static final int ALCH_LEVEL = 55;
	/** Of what others trade, the part that can be yours. */
	private static final double SHARE = 0.25;
	private static final long MAX_TAX = 5_000_000;
	/** Suggestions assume the item is bought and sold within this time, which is also how often buy limits reset. */
	static final int HOURS = 4;

	private Calc()
	{
	}

	/** 2% rounded down, at most 5M per item. Below 50 gp there is none. */
	static long tax(long price, int itemId)
	{
		return NO_TAX.contains(itemId) ? 0 : Math.min(price / 50, MAX_TAX);
	}

	static long afterTax(long price, int itemId)
	{
		return price - tax(price, itemId);
	}

	/** Lowest price that does not lose money. */
	static long breakEven(double cost, int itemId)
	{
		long v = Math.max(1, (long) Math.ceil(cost));
		if (NO_TAX.contains(itemId))
		{
			return v;
		}
		v = Math.max(v, Math.min((long) Math.floor(cost / 0.98), v + MAX_TAX) - 2);
		while (afterTax(v, itemId) < cost)
		{
			v++;
		}
		return v;
	}

	/**
	 * Price to buy at: the worse of the last one and the average of the last hour, so a single odd trade
	 * does not invent a margin that is not there. 0 if unknown.
	 */
	static long buyPrice(Item o)
	{
		if (o.low <= 0)
		{
			return 0;
		}
		long p = o.low;
		if (o.hour != null && o.hour.low > 0)
		{
			p = Math.max(p, (long) Math.ceil(o.hour.low));
		}
		if (o.day != null && o.day.low > 0 && (o.hour == null || o.hour.lowVolume < 5))
		{
			p = Math.max(p, (long) Math.ceil(o.day.low));
		}
		return p;
	}

	/** Price to sell at, with the same caution. 0 if unknown. */
	static long sellPrice(Item o)
	{
		if (o.high <= 0)
		{
			return 0;
		}
		long p = o.high;
		if (o.hour != null && o.hour.high > 0)
		{
			p = Math.min(p, (long) Math.floor(o.hour.high));
		}
		if (o.day != null && o.day.high > 0)
		{
			if (o.hour == null || o.hour.highVolume < 5)
			{
				p = Math.min(p, (long) Math.floor(o.day.high));
			}
			// Sudden rises rarely last: never count on selling more than 15% above yesterday's average.
			if (o.day.highVolume >= 5)
			{
				p = Math.min(p, (long) Math.floor(o.day.high * 1.15));
			}
		}
		return p;
	}

	/**
	 * Price to trade right now instead of waiting: what others are paying or asking.
	 *
	 * @param patient the price for those who wait
	 * @return 0 if it is unknown, older than a day or no different from waiting
	 */
	static long instantPrice(Item o, boolean buying, long patient, long nowSeconds)
	{
		long price = buying ? o.high : o.low;
		long time = buying ? o.highTime : o.lowTime;
		boolean worse = buying ? price > patient : price < patient;
		return price > 0 && patient > 0 && worse && nowSeconds - time <= 86400 ? price : 0;
	}

	/** Units per hour sold instantly by others. They fill your buy offers. */
	private static double sellersPerHour(Item o)
	{
		return ((o.hour == null ? 0 : o.hour.lowVolume) + (o.day == null ? 0 : o.day.lowVolume) / 24d) / 2;
	}

	/** Units per hour bought instantly by others. They fill your sell offers. */
	private static double buyersPerHour(Item o)
	{
		return ((o.hour == null ? 0 : o.hour.highVolume) + (o.day == null ? 0 : o.day.highVolume) / 24d) / 2;
	}

	/**
	 * The coins to count on for an offer.
	 *
	 * @param capital  what the player wrote, 0 or less if nothing
	 * @param coins    what is known to be there
	 * @param bankSeen that is everything there is, bank included
	 */
	static long money(long capital, long coins, boolean bankSeen)
	{
		return capital <= 0 ? coins : bankSeen ? Math.min(capital, coins) : capital;
	}

	/** Buying and selling one item. */
	static class Flip
	{
		Item item;
		long buy;
		long sell;
		long tax;
		/** Profit per unit, tax already taken. */
		long each;
		int quantity;
		/** The buy limit is already used up. */
		boolean limitReached;

		long total()
		{
			return each * quantity;
		}
	}

	/**
	 * @param capital   coins available
	 * @param limitUsed units of the buy limit already used
	 * @return null if there are no prices
	 */
	static Flip flip(Item o, long capital, int limitUsed)
	{
		Flip f = new Flip();
		f.item = o;
		f.buy = buyPrice(o);
		f.sell = sellPrice(o);
		if (f.buy <= 0 || f.sell <= 0)
		{
			return null;
		}
		f.tax = tax(f.sell, o.id);
		f.each = f.sell - f.tax - f.buy;
		if (o.id == BOND)
		{
			// A bond that has been bought cannot be sold again without paying a tenth of its value.
			f.each -= f.sell / 10;
		}
		// You will not be the only one: count on 1 of every 4 units, or far fewer when there is no room to outbid others.
		double share = f.sell - f.buy <= 2 ? 0.05 : SHARE;
		double bought = sellersPerHour(o) * share;
		double sold = buyersPerHour(o) * share;
		double byTime = bought > 0 && sold > 0 ? HOURS / (1 / bought + 1 / sold) : 0;
		double byLimit = o.limit > 0 ? Math.max(0, o.limit - limitUsed) : Integer.MAX_VALUE;
		f.limitReached = o.limit > 0 && byLimit == 0;
		f.quantity = (int) Math.min(Integer.MAX_VALUE, Math.floor(Math.min(Math.min(byLimit, byTime), (double) capital / f.buy)));
		return f;
	}

	/** Buying one item to cast High Alchemy on it, with a fire staff: each cast only spends a nature rune. */
	static class Alch
	{
		Item item;
		long buy;
		long rune;
		/** Profit per cast. */
		long each;
		int quantity;

		long total()
		{
			return each * quantity;
		}

		/** Paying more than this loses money. */
		long most()
		{
			return item.alch - rune;
		}
	}

	/**
	 * @param nature the nature rune, null if its price is unknown
	 * @return null if it cannot be alched or there are no prices
	 */
	static Alch alch(Item o, Item nature, long capital, int limitUsed)
	{
		Alch a = new Alch();
		a.item = o;
		a.buy = buyPrice(o);
		a.rune = nature == null ? 0 : buyPrice(nature);
		if (o.alch <= 0 || o.id == NATURE_RUNE || a.buy <= 0 || a.rune <= 0)
		{
			return null;
		}
		a.each = a.most() - a.buy;
		double byTime = Math.min(sellersPerHour(o) * SHARE, CASTS_PER_HOUR) * HOURS;
		double byLimit = o.limit > 0 ? Math.max(0, o.limit - limitUsed) : Integer.MAX_VALUE;
		a.quantity = (int) Math.floor(Math.min(Math.min(byLimit, byTime), (double) capital / (a.buy + a.rune)));
		return a;
	}

	/** The items that leave the most with High Alchemy and this capital, best first. */
	static List<Alch> bestAlchs(Collection<Item> items, Item nature, long capital, boolean members, Ledger ledger, long nowMs, int max)
	{
		List<Alch> l = new ArrayList<>();
		for (Item o : items)
		{
			if (o.id == BOND || (o.members && !members) || !isReliable(o, nowMs / 1000))
			{
				continue;
			}
			Alch a = alch(o, nature, capital, ledger.limitUsed(o.id, nowMs));
			if (a != null && a.each > 0 && a.quantity > 0)
			{
				l.add(a);
			}
		}
		l.sort(Comparator.comparingLong(Alch::total).reversed());
		return l.size() > max ? new ArrayList<>(l.subList(0, max)) : l;
	}

	/** Recent prices, enough trading and a margin similar to yesterday's. */
	static boolean isReliable(Item o, long nowSeconds)
	{
		if (o.high <= 0 || o.low <= 0 || o.day == null || o.day.high <= 0 || o.day.low <= 0)
		{
			return false;
		}
		if (nowSeconds - Math.min(o.highTime, o.lowTime) > 7200 || Math.min(sellersPerHour(o), buyersPerHour(o)) < 1)
		{
			return false;
		}
		double margin = (double) (o.high - o.low) / o.low;
		double usual = Math.max(0, (o.day.high - o.day.low) / o.day.low);
		return !(margin > 0.05 && margin > usual * 3) && !isSpiking(o);
	}

	/** Up 15% or more on yesterday with unusual activity: buying now is a gamble. */
	private static boolean isSpiking(Item o)
	{
		Item.Average h = o.hour;
		Item.Average d = o.day;
		if (h == null || h.high <= 0 || h.low <= 0 || h.highVolume < 3 || h.lowVolume < 3 || d.highVolume <= 0 || d.lowVolume <= 0)
		{
			return false;
		}
		double perHour = (d.highVolume + d.lowVolume) / 24d;
		return weighted(h) / weighted(d) >= 1.15 && perHour >= 1 && (h.highVolume + h.lowVolume) / perHour >= 2.5;
	}

	private static double weighted(Item.Average a)
	{
		return (a.high * a.highVolume + a.low * a.lowVolume) / (a.highVolume + a.lowVolume);
	}

	/**
	 * How often a flip at these prices would have worked with the prices of the last day: from each moment, whether the buy
	 * and then the sale would have filled within the usual hours.
	 *
	 * @param day every moment of the last day, not joined
	 * @return from 0 to 1, null if there is too little to tell
	 */
	static Double chance(List<Prices.Point> day, long buy, long sell)
	{
		long span = HOURS * 3600L;
		int tries = 0;
		int good = 0;
		for (int i = 0; day != null && i < day.size() && day.get(i).time + span <= day.get(day.size() - 1).time; i++)
		{
			tries++;
			boolean bought = false;
			for (int k = i; k < day.size() && day.get(k).time < day.get(i).time + span; k++)
			{
				Prices.Point p = day.get(k);
				if (!bought)
				{
					bought = p.low > 0 && p.low <= buy;
				}
				else if (p.high >= sell)
				{
					good++;
					break;
				}
			}
		}
		return tries < 12 ? null : (Double) ((double) good / tries);
	}

	/** The flips that leave the most with this capital, best first. */
	static List<Flip> bestFlips(Collection<Item> items, long capital, boolean members, Ledger ledger, long nowMs, int max)
	{
		List<Flip> l = new ArrayList<>();
		for (Item o : items)
		{
			if (o.id == BOND || (o.members && !members) || !isReliable(o, nowMs / 1000))
			{
				continue;
			}
			Flip f = flip(o, capital, ledger.limitUsed(o.id, nowMs));
			if (f != null && f.each >= f.buy * MIN_RETURN && f.each <= f.buy && f.quantity > 0)
			{
				l.add(f);
			}
		}
		l.sort(Comparator.comparingLong(Flip::total).reversed());
		return l.size() > max ? new ArrayList<>(l.subList(0, max)) : l;
	}

	/**
	 * What an offer will leave once it is completed, tax taken: a purchase, if it is then resold at today's price.
	 *
	 * @param paid what each unit cost, null if unknown
	 * @return null if it cannot be known
	 */
	static Long expected(Offer o, Item item, Double paid)
	{
		double buy = o.isBuy() ? o.unitCost() : paid == null ? -1 : paid;
		long sell = o.isBuy() ? item == null ? 0 : sellPrice(item) : o.isFinished() ? (long) o.average() : o.price;
		int units = o.isFinished() ? o.filled : o.total;
		return buy < 0 || sell <= 0 || units == 0 ? null : (Long) Math.round((afterTax(sell, o.itemId) - buy) * units);
	}

	/** What a purchase will leave with High Alchemy instead of reselling it. Null if it cannot be known. */
	static Long expectedAlch(Offer o, Item item, Item nature)
	{
		Alch a = item == null || !o.isBuy() ? null : alch(item, nature, 0, 0);
		int units = o.isFinished() ? o.filled : o.total;
		return a == null || units == 0 ? null : (Long) Math.round((a.most() - o.unitCost()) * units);
	}

	enum Advice
	{
		/** Completed or cancelled: collect it. */
		COLLECT,
		/** Someone trades at a better price: move yours. */
		MOVE,
		/** Moving the price would no longer leave a profit. */
		NO_PROFIT,
		/** Good price, just wait. */
		WAIT,
		/** No recent price to compare with. */
		UNKNOWN
	}

	/** What to do with an offer that is in a slot. */
	static class SlotAdvice
	{
		Advice advice = Advice.UNKNOWN;
		long newPrice;
	}

	/**
	 * @param nature the nature rune, for what is bought to cast High Alchemy on it
	 * @param paid   what each unit cost, null if unknown
	 */
	static SlotAdvice advise(Offer offer, Item item, Item nature, Double paid, long nowMs)
	{
		double cost = paid == null ? 0 : paid;
		SlotAdvice a = new SlotAdvice();
		if (offer.isFinished())
		{
			a.advice = Advice.COLLECT;
			return a;
		}
		long market = item == null ? 0 : offer.isBuy() ? item.low : item.high;
		long marketTime = item == null ? 0 : offer.isBuy() ? item.lowTime : item.highTime;
		if (market <= 0 || nowMs / 1000 - marketTime > 7200)
		{
			return a;
		}
		boolean behind = offer.isBuy() ? offer.price < market : offer.price > market;
		// Trades from before the offer was placed say nothing about it.
		if (!behind || (!offer.late && marketTime * 1000 <= offer.placed))
		{
			a.advice = Advice.WAIT;
			return a;
		}
		a.newPrice = Math.max(1, offer.isBuy() ? market + 1 : market - 1);
		Alch alch = offer.isBuy() && offer.purpose == Offer.ALCH ? alch(item, nature, 0, 0) : null;
		boolean loses = offer.isBuy()
			// Something to keep is bought because it is needed, not to make money.
			? offer.purpose != Offer.KEEP && (alch != null ? alch.most() <= a.newPrice : item.high > 0 && afterTax(item.high, item.id) <= a.newPrice)
			: cost > 0 && afterTax(a.newPrice, item.id) < cost;
		a.advice = loses ? Advice.NO_PROFIT : Advice.MOVE;
		return a;
	}
}
