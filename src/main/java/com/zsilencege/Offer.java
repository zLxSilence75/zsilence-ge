package com.zsilencege;

import com.google.gson.annotations.SerializedName;

/**
 * One Grand Exchange offer, from the moment it is placed until it is finished.
 * The short JSON names are the ones zsilence.com expects. Fields starting with "local" never leave this computer.
 */
class Offer
{
	/** What something is bought for. In this order a sale uses it up. */
	static final int RESELL = 0;
	static final int ALCH = 1;
	static final int KEEP = 2;

	/** Random identifier. It says nothing about the player. */
	@SerializedName("u")
	String uid;
	/** Short hash that tells one character from another. It is not the name. */
	@SerializedName("per")
	String character;
	@SerializedName("id")
	int itemId;
	@SerializedName("n")
	String name;
	/** 1 buy, 0 sell. */
	@SerializedName("c")
	int buy;
	@SerializedName("total")
	int total;
	@SerializedName("cant")
	int filled;
	/** Coins exchanged so far, before tax. */
	@SerializedName("gp")
	long coins;
	@SerializedName("precio")
	long price;
	@SerializedName("t0")
	long placed;
	/** First time something was bought or sold. Null while nothing has. */
	@SerializedName("t1")
	Long firstFill;
	@SerializedName("t")
	long updated;
	/** 1 when it is completed, cancelled or collected. */
	@SerializedName("fin")
	int finished;
	@SerializedName("av")
	int alert;

	/** Only for sales of something not bought with the plugin on: what each unit cost, as the player says. Null if unknown. */
	@SerializedName("coste")
	Double cost;
	/** 1 for a sale the player does not want in the profit. */
	@SerializedName("fuera")
	int excluded;

	/** Only for buys: what the player wants it for (RESELL, ALCH or KEEP). */
	@SerializedName("para")
	int purpose;
	/** Coins each unit gave with High Alchemy, runes already taken off. Null while it has not been alched. */
	@SerializedName("da")
	Double alchedFor;
	@SerializedName("ta")
	Long alchedAt;

	/** What only the player knows (the fields above) was changed here and the website does not know yet. */
	@SerializedName("localChoice")
	boolean choiceDirty;
	/** There is something the website does not know yet. */
	@SerializedName("localDirty")
	boolean dirty;
	/** The website has already received this offer at least once. */
	@SerializedName("localKnown")
	boolean known;
	/** It was already placed when the plugin first saw it, so the real start is unknown. */
	@SerializedName("localLate")
	boolean late;
	/** When the alert was last switched here, so an older answer from the website does not undo it. */
	transient long alertChanged;

	boolean isBuy()
	{
		return buy == 1;
	}

	/** Something only the player knows has been said about this offer. */
	boolean hasChoice()
	{
		return cost != null || excluded == 1 || purpose != RESELL;
	}

	boolean isFinished()
	{
		return finished == 1;
	}

	/** Average price per unit of what has been exchanged. */
	double average()
	{
		return filled == 0 ? price : Math.round(coins * 100d / filled) / 100d;
	}

	/** What each unit costs: what has been paid if nothing else will be bought, or else the price offered. */
	double unitCost()
	{
		return isFinished() || filled == total ? average() : price;
	}

	Offer copy()
	{
		Offer o = new Offer();
		o.uid = uid;
		o.character = character;
		o.itemId = itemId;
		o.name = name;
		o.buy = buy;
		o.total = total;
		o.filled = filled;
		o.coins = coins;
		o.price = price;
		o.placed = placed;
		o.firstFill = firstFill;
		o.updated = updated;
		o.finished = finished;
		o.alert = alert;
		o.cost = cost;
		o.excluded = excluded;
		o.purpose = purpose;
		o.alchedFor = alchedFor;
		o.alchedAt = alchedAt;
		o.choiceDirty = choiceDirty;
		o.dirty = dirty;
		o.known = known;
		o.late = late;
		return o;
	}
}
