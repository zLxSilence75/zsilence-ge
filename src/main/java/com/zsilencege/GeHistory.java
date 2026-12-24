package com.zsilencege;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the history window of the Grand Exchange, to add what was traded while RuneLite was closed.
 * It is given each piece of the window in order. The newest trade goes first.
 */
class GeHistory
{
	private static final Pattern NUMBER = Pattern.compile("\\d[\\d,.]*");
	private static final long SECOND = 1000;

	static class Entry
	{
		boolean buy;
		int itemId;
		int quantity;
		/** Coins exchanged, before tax. */
		long coins;
		/** When it is taken to have happened. The game does not say it. */
		long time;

		boolean sameAs(Entry o)
		{
			return buy == o.buy && itemId == o.itemId && quantity == o.quantity && coins == o.coins;
		}
	}

	/** For sales whose total is only known after tax. */
	private static final double MARGIN = 0.025;

	private final List<Entry> entries = new ArrayList<>();
	/** The row being read. */
	private Entry row;

	void read(String widgetText, int itemId, int quantity)
	{
		String text = widgetText == null ? "" : widgetText.replaceAll("<br>", " ").replaceAll("<[^>]*>", "").trim();
		if (text.startsWith("Bought") || text.startsWith("Sold"))
		{
			row = new Entry();
			row.buy = text.startsWith("Bought");
		}
		else if (row != null && itemId > 0)
		{
			row.itemId = itemId;
			row.quantity = quantity;
		}
		else if (row != null && row.itemId > 0 && text.contains("coin"))
		{
			// A sale with tax says what was received and, in brackets, the total before it: "980 coins (1,000 - 20)".
			int bracket = text.indexOf('(');
			Matcher m = NUMBER.matcher(bracket < 0 ? text : text.substring(bracket));
			if (row.quantity > 0 && m.find())
			{
				row.coins = Long.parseLong(m.group().replaceAll("\\D", ""));
				if (row.coins >= row.quantity)
				{
					entries.add(row);
				}
			}
			row = null;
		}
	}

	/**
	 * The trades that are not among the known offers. Each known offer explains only one row.
	 * If only the beginning of an offer was seen, because it went on with RuneLite closed, just the rest is missing.
	 * As the game does not say when they happened, they are put right before the next one that is known.
	 */
	List<Entry> missing(List<Offer> known, long now)
	{
		List<Offer> left = new ArrayList<>();
		for (Offer o : known)
		{
			if (o.filled > 0)
			{
				left.add(o);
			}
		}
		Collections.reverse(left);
		Offer[] match = new Offer[entries.size()];
		for (double margin : new double[]{0, MARGIN})
		{
			for (int i = 0; i < match.length; i++)
			{
				if (match[i] == null)
				{
					match[i] = take(left, entries.get(i), margin);
				}
			}
		}
		for (int i = 0; i < match.length; i++)
		{
			if (match[i] == null && takeBeginning(left, entries.get(i)))
			{
				// The rest may have been added before.
				match[i] = take(left, entries.get(i), MARGIN);
			}
		}
		List<Entry> l = new ArrayList<>();
		long time = now;
		for (int i = 0; i < match.length; i++)
		{
			if (match[i] != null)
			{
				time = Math.min(time, match[i].updated);
				continue;
			}
			time -= SECOND;
			entries.get(i).time = time;
			l.add(entries.get(i));
		}
		return l;
	}

	private static Offer take(List<Offer> known, Entry e, double margin)
	{
		for (int k = 0; k < known.size(); k++)
		{
			Offer o = known.get(k);
			if (o.itemId == e.itemId && o.isBuy() == e.buy && o.filled == e.quantity && Math.abs(o.coins - e.coins) <= o.coins * margin)
			{
				return known.remove(k);
			}
		}
		return null;
	}

	/** Leaves in the entry only what was traded after the plugin stopped looking. */
	private static boolean takeBeginning(List<Offer> known, Entry e)
	{
		for (int k = 0; k < known.size(); k++)
		{
			Offer o = known.get(k);
			if (o.isFinished() && o.itemId == e.itemId && o.isBuy() == e.buy && o.filled < e.quantity && e.quantity <= o.total
				&& e.coins - o.coins >= e.quantity - o.filled)
			{
				known.remove(k);
				e.quantity -= o.filled;
				e.coins -= o.coins;
				return true;
			}
		}
		return false;
	}
}
