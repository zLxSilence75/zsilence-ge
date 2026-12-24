package com.zsilencege;

import static net.runelite.api.GrandExchangeOfferState.BOUGHT;
import static net.runelite.api.GrandExchangeOfferState.BUYING;
import static net.runelite.api.GrandExchangeOfferState.CANCELLED_BUY;
import static net.runelite.api.GrandExchangeOfferState.EMPTY;
import static net.runelite.api.GrandExchangeOfferState.SELLING;
import static net.runelite.api.GrandExchangeOfferState.SOLD;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.Gson;
import java.util.List;
import net.runelite.api.GrandExchangeOfferState;
import org.junit.Test;

public class OfferTrackerTest
{
	private static final int BAR = 2361;
	private OfferTracker t = new OfferTracker("abc", null);
	private long now = 1_800_000_000_000L;

	private boolean see(int slot, GrandExchangeOfferState state, int total, long price, int filled, long coins, boolean late, boolean alert)
	{
		now += 600;
		return t.update(slot, state, BAR, "Adamantite bar", total, price, filled, coins, now, late, alert, Offer.RESELL);
	}

	private boolean see(GrandExchangeOfferState state, int total, long price, int filled, long coins)
	{
		return see(0, state, total, price, filled, coins, false, false);
	}

	private boolean empty(boolean late)
	{
		now += 600;
		return t.update(0, EMPTY, 0, "", 0, 0, 0, 0, now, late, false, Offer.RESELL);
	}

	@Test
	public void aBuyFromStartToEnd()
	{
		assertFalse(empty(false));
		assertTrue(see(BUYING, 100, 2000, 0, 0));
		assertFalse("the same thing again is not news", see(BUYING, 100, 2000, 0, 0));
		String uid = t.slot(0).uid;
		assertTrue(see(BUYING, 100, 2000, 40, 79_000));
		long first = t.slot(0).firstFill;
		assertTrue(see(BUYING, 100, 2000, 100, 198_000));
		assertTrue("full is finished even before the slot says so", t.slot(0).isFinished());
		assertFalse(see(BOUGHT, 100, 2000, 100, 198_000));
		assertEquals(uid, t.slot(0).uid);
		assertEquals(first, (long) t.slot(0).firstFill);
		assertEquals(1980, t.slot(0).average(), 0.001);
		assertTrue(empty(false));
		assertNull(t.slot(0));
		assertEquals(1, t.all().size());
	}

	@Test
	public void whatABuyIsForIsKept()
	{
		t.update(0, BUYING, BAR, "Adamantite bar", 10, 2000, 0, 0, now, false, false, Offer.KEEP);
		assertEquals(Offer.KEEP, t.slot(0).purpose);
		assertTrue("the website has to know", t.slot(0).choiceDirty);
		see(BOUGHT, 10, 2000, 10, 20_000);
		assertEquals("nothing said later changes it", Offer.KEEP, t.slot(0).purpose);
		empty(false);
		t.update(0, SELLING, BAR, "Adamantite bar", 10, 2100, 0, 0, now, false, false, Offer.KEEP);
		assertEquals("a sale is for nothing else", Offer.RESELL, t.slot(0).purpose);
		assertFalse(t.slot(0).choiceDirty);
	}

	@Test
	public void theSameOfferPlacedAgainIsAnother()
	{
		see(BUYING, 100, 2000, 0, 0);
		see(BOUGHT, 100, 2000, 100, 200_000);
		String first = t.slot(0).uid;
		see(BUYING, 100, 2000, 0, 0);
		assertNotEquals(first, t.slot(0).uid);
		assertEquals(2, t.all().size());
	}

	@Test
	public void whatHappenedWhileAway()
	{
		see(BUYING, 100, 2000, 10, 20_000);
		String uid = t.slot(0).uid;
		t = new OfferTracker("abc", new Gson().fromJson(new Gson().toJson(t.save()), OfferTracker.Saved.class));
		see(0, BOUGHT, 100, 2000, 100, 199_000, true, false);
		assertEquals("same offer after logging in again", uid, t.slot(0).uid);
		assertEquals(199_000, t.slot(0).coins);

		// Collected and replaced from the phone.
		see(0, BUYING, 100, 2100, 0, 0, true, false);
		assertNotEquals(uid, t.slot(0).uid);
		assertTrue(t.slot(0).late);
		empty(true);
		assertEquals("the one that never bought anything is forgotten", 1, t.all().size());
	}

	@Test
	public void anotherOfferWithAnotherPriceAfterBeingAway()
	{
		see(BUYING, 100, 2000, 10, 20_000);
		see(0, BUYING, 100, 2050, 30, 61_000, true, false);
		assertEquals(2, t.all().size());
		assertEquals(10, t.all().get(0).filled);
		assertTrue(t.all().get(0).isFinished());
	}

	@Test
	public void changingThePriceKeepsTheOffer()
	{
		see(BUYING, 100, 2000, 10, 20_000);
		String uid = t.slot(0).uid;
		t.slot(0).dirty = false;
		assertTrue(see(BUYING, 100, 2050, 10, 20_000));
		assertEquals(uid, t.slot(0).uid);
		assertEquals(2050, t.slot(0).price);
		assertTrue(t.slot(0).dirty);
	}

	@Test
	public void cancelled()
	{
		see(BUYING, 100, 2000, 30, 60_000);
		see(CANCELLED_BUY, 100, 2000, 30, 60_000);
		assertTrue(t.slot(0).isFinished());
		empty(false);
		assertEquals(30, t.all().get(0).filled);

		see(0, SELLING, 5, 9, 0, 0, false, true);
		assertEquals(1, t.slot(0).alert);
		t.slot(0).known = true;
		empty(false);
		assertEquals("the website has to know it is gone", 2, t.all().size());
		t.all().get(1).dirty = false;
		t.tidy();
		assertEquals(1, t.all().size());
	}

	@Test
	public void missingCoinsAreWorkedOut()
	{
		see(SOLD, 10, 500, 10, 0);
		assertEquals(5000, t.slot(0).coins);
		assertEquals("nothing left to be alerted about", 0, t.slot(0).alert);
	}

	@Test
	public void damagedFilesDoNotBreakAnything()
	{
		Gson g = new Gson();
		for (String s : List.of("{}", "null", "{\"slots\":null,\"history\":null}", "{\"slots\":[{}],\"history\":[null,{\"u\":\"x\"}]}"))
		{
			assertTrue(new OfferTracker("abc", g.fromJson(s, OfferTracker.Saved.class)).all().isEmpty());
		}
	}

	@Test
	public void historyHasALimit()
	{
		for (int i = 0; i < OfferTracker.MAX_HISTORY + 50; i++)
		{
			see(BOUGHT, 1, 100 + i, 1, 100 + i);
			empty(false);
		}
		assertEquals(OfferTracker.MAX_HISTORY, t.all().size());
		assertEquals(150, t.all().get(0).price);
	}
}
