package com.zsilencege;

/** Suggestion for the offer being set up right now. Immutable. */
class OfferHelp
{
	final int itemId;
	final String name;
	final boolean buying;
	/** Whether the offer will start with its alert on. */
	final boolean alert;
	/** Null while there are no prices. */
	final Calc.Flip flip;
	/** Null when selling, or if it cannot be alched. It may leave a loss. */
	final Calc.Alch alch;
	/** Price to buy or sell at once, 0 if there is none to offer. */
	final long instant;
	/** Seconds since the last trade at the price suggested, 0 if unknown. */
	final long age;
	/** Average price paid for the units still held, 0 if unknown. */
	final double cost;
	/** Price written in the window of the game, 0 if there is none. */
	final long typed;
	/** What a buy is for: Offer.RESELL, ALCH or KEEP. */
	final int purpose;

	/**
	 * @param chosen  what the player says it is for, null to use whatever leaves more
	 * @param canAlch the character has the Magic level that High Alchemy needs
	 */
	OfferHelp(int itemId, String name, boolean buying, boolean alert, Item item, Item nature, Ledger ledger, long coins, long typed, long now, Integer chosen, boolean canAlch)
	{
		this.itemId = itemId;
		this.name = name;
		this.buying = buying;
		this.alert = alert;
		this.typed = typed;
		flip = item == null ? null : Calc.flip(item, coins, ledger.limitUsed(itemId, now));
		alch = item == null || !buying ? null : Calc.alch(item, nature, coins, ledger.limitUsed(itemId, now));
		boolean better = canAlch && alchPays() && (flip == null || alch.each > flip.each);
		purpose = !buying ? Offer.RESELL : chosen != null ? chosen : better ? Offer.ALCH : Offer.RESELL;
		instant = item == null ? 0 : Calc.instantPrice(item, buying, price(), now / 1000);
		long last = item == null ? 0 : buying ? item.lowTime : item.highTime;
		age = last == 0 ? 0 : Math.max(0, now / 1000 - last);
		Ledger.Holding h = ledger.holdings.get(itemId);
		cost = h == null ? 0 : h.average();
	}

	/** Price to offer, 0 if unknown. */
	long price()
	{
		return flip == null ? 0 : buying ? flip.buy : flip.sell;
	}

	/** Units to buy, 0 if there is nothing to suggest. The game already fills in the quantity when selling. */
	int quantity()
	{
		return flip == null || !buying || purpose == Offer.KEEP ? 0 : toAlch() ? alch.quantity : flip.quantity;
	}

	/** It is being bought to cast High Alchemy on it. */
	boolean toAlch()
	{
		return alch != null && purpose == Offer.ALCH;
	}

	boolean alchPays()
	{
		return alch != null && alch.each > 0;
	}

	/** The most that can be paid, or the least that can be asked, without losing money. 0 if unknown. */
	long limit()
	{
		if (!buying)
		{
			return cost > 0 ? Calc.breakEven(cost, itemId) : 0;
		}
		return flip == null || purpose == Offer.KEEP || itemId == Calc.BOND ? 0 : Math.max(0, toAlch() ? alch.most() : flip.sell - flip.tax);
	}

	/** Profit per unit at the price written in the game, tax already taken. Null if it cannot be known. */
	Long eachTyped()
	{
		if (typed <= 0 || flip == null || purpose == Offer.KEEP || (!buying && cost <= 0))
		{
			return null;
		}
		return buying ? (toAlch() ? alch.most() : flip.sell - flip.tax) - typed : Math.round(Calc.afterTax(typed, itemId) - cost);
	}

	/** Profit per unit when reselling at the suggested price, tax already taken. */
	long each()
	{
		return buying ? flip.each : Math.round(flip.sell - flip.tax - cost);
	}
}
