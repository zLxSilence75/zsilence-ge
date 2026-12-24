package com.zsilencege;

/** What the OSRS Wiki knows about an item and its prices. A price of 0 means unknown. Times are in seconds. Prices never changes one: it puts a new one in its place. */
class Item
{
	/** Average prices and units exchanged over a period. */
	static class Average
	{
		/** Paid by people who buy instantly. This is what a seller gets. */
		double high;
		/** Accepted by people who sell instantly. This is what a patient buyer pays. */
		double low;
		long highVolume;
		long lowVolume;
	}

	int id;
	String name;
	boolean members;
	/** 4-hour buy limit, 0 if unknown. */
	int limit;
	/** Coins given by High Alchemy, 0 if it cannot be alched. */
	int alch;
	long high;
	long highTime;
	long low;
	long lowTime;
	Average hour;
	Average day;

	Item copy()
	{
		Item o = new Item();
		o.id = id;
		o.name = name;
		o.members = members;
		o.limit = limit;
		o.alch = alch;
		o.high = high;
		o.highTime = highTime;
		o.low = low;
		o.lowTime = lowTime;
		o.hour = hour;
		o.day = day;
		return o;
	}
}
