package com.zsilencege;

import java.util.Collections;
import java.util.List;

/** Everything the panel shows, copied so that the interface never touches what the game is changing. */
class View
{
	/** The character has been seen at least once since the client started. */
	boolean ready;
	boolean members;
	/** Copies of the offers in the slots, null where there is none. */
	List<Offer> slots = Collections.emptyList();
	Ledger ledger = new Ledger(Collections.emptyList());
	/** With the other characters of this computer too. Null if there are no more. */
	Ledger everyone;
	/** Trades in the history window of the Grand Exchange that the plugin did not see. */
	List<Missing> missing = Collections.emptyList();
	/** When RuneLite was opened. */
	long session;
	/** Coins and platinum tokens in the inventory, and in the bank once it has been opened. */
	long coins;
	/** What is in the bank is known. */
	boolean bankSeen;
	/** Null when no offer is being set up. */
	OfferHelp help;

	/** A trade that can be added. */
	static class Missing
	{
		GeHistory.Entry entry;
		String name;
	}

	boolean linked;
	String code;
	boolean deviceAdded;
	SiteLink.Problem problem = SiteLink.Problem.NONE;
}
