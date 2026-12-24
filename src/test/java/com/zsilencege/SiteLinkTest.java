package com.zsilencege;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.runelite.api.GrandExchangeOfferState;
import okhttp3.OkHttpClient;
import org.junit.Before;
import org.junit.Test;

public class SiteLinkTest
{
	private static class FakeSite extends SiteApi
	{
		int status = 200;
		boolean linked;
		boolean codeWaiting;
		/** While true, answers wait in the queue. */
		boolean slow;
		String key;
		JsonObject alerts = new JsonObject();
		String sales = "[]";
		String buys = "[]";
		long version = 7;
		final List<Long> asked = new ArrayList<>();
		final List<JsonArray> received = new ArrayList<>();
		final List<String> switched = new ArrayList<>();
		final List<Runnable> waiting = new ArrayList<>();

		FakeSite()
		{
			super(new OkHttpClient(), new Gson(), false);
		}

		private void reply(Answer a, String json)
		{
			int s = status;
			Runnable r = () -> a.accept(s, new Gson().fromJson(s == 200 ? json : s == 404 ? "{\"error\":\"x\"}" : "{}", JsonObject.class));
			if (slow)
			{
				waiting.add(r);
			}
			else
			{
				r.run();
			}
		}

		@Override
		void requestCode(String key, Answer a)
		{
			this.key = key;
			reply(a, "{\"codigo\":\"ABCD2345\",\"dura\":600}");
		}

		@Override
		void isLinked(String key, Answer a)
		{
			reply(a, "{\"enlazado\":" + linked + ",\"codigo\":" + codeWaiting + "}");
		}

		@Override
		void sendOffers(String key, JsonArray offers, long seen, Answer a)
		{
			received.add(offers);
			asked.add(seen);
			reply(a, "{\"ok\":true,\"malos\":[],\"av\":" + alerts + ",\"n\":" + version + ",\"ventas\":" + sales + ",\"compras\":" + buys + "}");
		}

		@Override
		void setAlert(String key, String uid, boolean on, Answer a)
		{
			switched.add(uid + on);
			reply(a, "{\"ok\":true}");
		}

		@Override
		void disconnect(String key, Answer a)
		{
			reply(a, "{\"ok\":true}");
		}
	}

	private final FakeSite site = new FakeSite();
	private final OfferTracker tracker = new OfferTracker("abc", null);
	private final List<String> opened = new ArrayList<>();
	private String key = "";
	private String linked = "";
	private long now = System.currentTimeMillis();
	private SiteLink link;

	@Before
	public void setUp()
	{
		link = new SiteLink(site, new Gson(), new SiteLink.Settings()
		{
			@Override
			public String key()
			{
				return key;
			}

			@Override
			public String linked()
			{
				return linked;
			}

			@Override
			public void save(String k, String l)
			{
				key = k;
				linked = l;
			}
		}, Runnable::run, opened::add, () -> { }, () -> { });
		link.setTracker(tracker);
	}

	private void offer(int slot, int filled, boolean alert)
	{
		tracker.update(slot, GrandExchangeOfferState.BUYING, 2361, "Adamantite bar", 100, 2000, filled, filled * 2000L, now, false, alert, Offer.RESELL);
	}

	private void tick()
	{
		now += 5000;
		link.tick(now);
	}

	private void connect()
	{
		link.connect();
		site.linked = true;
		tick();
	}

	@Test
	public void nothingIsSentBeforeConnecting()
	{
		offer(0, 10, true);
		tick();
		tick();
		assertTrue(site.received.isEmpty());
	}

	@Test
	public void connectingSendsEverything()
	{
		offer(0, 10, true);
		link.connect();
		assertTrue(site.key.matches("[\\w-]{43}"));
		assertEquals("ABCD2345", link.code());
		assertEquals("https://zsilence.com/operaciones/plugin#ABCD2345", opened.get(0));
		tick();
		assertFalse(link.isLinked());
		site.linked = true;
		tick();
		assertTrue(link.isLinked());
		assertNull(link.code());
		assertEquals(1, site.received.size());
		JsonObject o = site.received.get(0).get(0).getAsJsonObject();
		assertEquals(1, o.get("av").getAsInt());
		assertEquals(20_000, o.get("gp").getAsLong());
		assertFalse("private fields stay here", o.toString().contains("local"));
		tick();
		assertEquals("nothing new, nothing sent", 1, site.received.size());
		now += 20_000;
		offer(0, 20, true);
		tick();
		assertEquals(2, site.received.size());
	}

	@Test
	public void anotherDeviceCanBeAddedWithoutDisconnecting()
	{
		offer(0, 10, true);
		connect();
		String sameKey = key;
		String sameLink = linked;
		int pages = opened.size();
		int sent = site.received.size();
		site.codeWaiting = true;
		link.connect();
		assertEquals("ABCD2345", link.code());
		assertEquals("the browser is not opened", pages, opened.size());
		tick();
		assertEquals("still waiting for the phone", "ABCD2345", link.code());
		site.codeWaiting = false;
		tick();
		assertNull(link.code());
		assertTrue(link.deviceAdded());
		assertTrue(link.isLinked());
		assertEquals(sameKey, key);
		assertEquals(sameLink, linked);
		assertEquals("nothing is sent twice", sent, site.received.size());
	}

	@Test
	public void theCodeExpires()
	{
		link.connect();
		now += 601_000;
		link.tick(now);
		assertNull(link.code());
		assertEquals(SiteLink.Problem.CODE_EXPIRED, link.problem());
	}

	@Test
	public void withoutConnectionItIsKeptAndTriedAgain()
	{
		connect();
		site.status = 0;
		offer(0, 10, false);
		tick();
		assertEquals(SiteLink.Problem.NO_CONNECTION, link.problem());
		assertTrue(tracker.slot(0).dirty);
		int before = site.received.size();
		site.status = 200;
		tick();
		assertEquals("not insisting right away", before, site.received.size());
		now += 61_000;
		link.tick(now);
		assertFalse(tracker.slot(0).dirty);
		assertEquals(SiteLink.Problem.NONE, link.problem());
	}

	@Test
	public void theWebsiteIsAskedMoreOftenWhileWatching()
	{
		connect();
		int before = site.received.size();
		now += 30_000;
		link.tick(now);
		assertEquals("nobody is looking", before, site.received.size());
		link.setWatching(true, now);
		tick();
		assertEquals("asked as soon as the panel is opened", before + 1, site.received.size());
		tick();
		assertEquals(before + 1, site.received.size());
		now += 20_000;
		link.tick(now);
		assertEquals(before + 2, site.received.size());
		now += 180_000;
		link.setWatching(true, now);
		link.tick(now);
		assertEquals(before + 3, site.received.size());
		now += 30_000;
		link.tick(now);
		assertEquals("nothing has changed for a while", before + 3, site.received.size());
		now += 30_000;
		link.tick(now);
		assertEquals(before + 4, site.received.size());
	}

	@Test
	public void anOfferFillingLittleByLittleIsNotSentAtEveryStep()
	{
		connect();
		offer(0, 0, false);
		tick();
		now += 30_000;
		int before = site.received.size();
		offer(0, 5, false);
		link.tick(now);
		assertEquals("the first units go at once", before + 1, site.received.size());
		before++;
		now += 5_000;
		offer(0, 10, false);
		link.tick(now);
		assertEquals("a few more units can wait", before, site.received.size());
		now += 5_000;
		offer(0, 20, false);
		link.tick(now);
		assertEquals(before, site.received.size());
		now += 15_000;
		link.tick(now);
		assertEquals(before + 1, site.received.size());
		assertEquals(20, site.received.get(before).get(0).getAsJsonObject().get("cant").getAsInt());
		now += 5_000;
		offer(0, 100, true);
		link.tick(now);
		assertEquals("a finished offer goes at once", before + 2, site.received.size());
	}

	@Test
	public void whatChangesWhileSendingIsSentLater()
	{
		connect();
		offer(0, 10, false);
		site.slow = true;
		tick();
		offer(0, 60, false);
		tick();
		int before = site.received.size();
		site.slow = false;
		site.waiting.remove(0).run();
		assertTrue(tracker.slot(0).dirty);
		now += 20_000;
		tick();
		assertEquals(before + 1, site.received.size());
		assertEquals(60, site.received.get(before).get(0).getAsJsonObject().get("cant").getAsInt());
	}

	@Test
	public void alertsInBothDirections()
	{
		offer(0, 10, false);
		connect();
		String uid = tracker.slot(0).uid;
		link.setAlert(uid, true);
		assertEquals(uid + "true", site.switched.get(0));

		// An answer from before the switch does not undo it.
		site.alerts.addProperty(uid, 0);
		offer(0, 11, false);
		now += 20_000;
		tick();
		assertEquals(1, tracker.slot(0).alert);

		// Switched off on the website: it arrives with the next answer.
		tracker.slot(0).alertChanged = 0;
		offer(0, 12, false);
		now += 20_000;
		tick();
		assertEquals(0, tracker.slot(0).alert);

		site.status = 0;
		link.setAlert(uid, true);
		assertEquals("it could not be switched, so it is not shown as on", 0, tracker.slot(0).alert);
	}

	@Test
	public void theAlertIsCheckedEveryFiveMinutes()
	{
		offer(0, 10, false);
		connect();
		int before = site.received.size();
		now += 301_000;
		link.tick(now);
		assertEquals(before + 1, site.received.size());
		assertEquals(0, site.received.get(before).size());
	}

	@Test
	public void disconnectedFromTheWebsite()
	{
		connect();
		site.status = 404;
		offer(0, 10, false);
		tick();
		assertFalse(link.isLinked());
		assertEquals(SiteLink.Problem.DISCONNECTED, link.problem());
		site.status = 200;
		connect();
		assertTrue(link.isLinked());
		assertFalse("the history is sent again", tracker.slot(0).dirty);
		link.disconnect();
		assertEquals("", key);
		assertFalse(link.isLinked());
	}

	@Test
	public void longHistoriesGoInParts()
	{
		for (int i = 0; i < 450; i++)
		{
			tracker.update(1, GrandExchangeOfferState.BOUGHT, 2361, "Adamantite bar", 1, 1000 + i, 1, 1000 + i, now, false, false, Offer.RESELL);
			tracker.update(1, GrandExchangeOfferState.EMPTY, 0, "", 0, 0, 0, 0, now, false, false, Offer.RESELL);
		}
		connect();
		tick();
		tick();
		tick();
		assertEquals(3, site.received.size());
		assertEquals(50, site.received.get(2).size());
		assertTrue(new Gson().toJson(site.received.get(0)).length() < 100_000);
		assertNotNull(tracker.sentTo);
	}

	private JsonObject last()
	{
		return site.received.get(site.received.size() - 1).get(0).getAsJsonObject();
	}

	@Test
	public void whatABuyIsForGoesBothWays()
	{
		offer(0, 100, false);
		connect();
		String uid = tracker.slot(0).uid;
		assertFalse("nothing is said unless it is chosen here", last().has("para"));

		link.setPurpose(Collections.singletonList(uid), Offer.ALCH, 1500d);
		tick();
		assertEquals(1, last().get("para").getAsInt());
		assertEquals(1500, last().get("da").getAsDouble(), 0);
		assertTrue(last().has("ta"));
		assertFalse(last().has("coste"));
		assertFalse(tracker.slot(0).choiceDirty || tracker.slot(0).dirty);

		// Changed on the website.
		site.buys = "[{\"u\":\"" + uid + "\",\"para\":2,\"da\":null,\"ta\":null}]";
		now += 301_000;
		link.tick(now);
		assertEquals(Offer.KEEP, tracker.slot(0).purpose);
		assertNull(tracker.slot(0).alchedFor);
		assertNull(tracker.slot(0).alchedAt);
		assertFalse(tracker.slot(0).choiceDirty);
	}

	@Test
	public void whatASaleCostGoesBothWays()
	{
		tracker.update(0, GrandExchangeOfferState.SOLD, 1619, "Uncut ruby", 3, 983, 3, 2949, now, false, false, Offer.RESELL);
		connect();
		String uid = tracker.slot(0).uid;
		assertFalse("nothing is said about the cost unless it is chosen here", last().has("coste") || last().has("fuera"));
		assertEquals(0L, (long) site.asked.get(0));

		link.setCost(uid, 900d);
		tick();
		assertEquals(900, last().get("coste").getAsDouble(), 0);
		assertEquals(0, last().get("fuera").getAsInt());
		assertEquals("only what is new is asked for", 7L, (long) site.asked.get(1));
		assertFalse(tracker.slot(0).choiceDirty || tracker.slot(0).dirty);

		// Changed on the website.
		site.sales = "[{\"u\":\"" + uid + "\",\"coste\":850.5,\"fuera\":1},{\"u\":\"another\",\"coste\":null,\"fuera\":0}]";
		site.version = 9;
		now += 301_000;
		link.tick(now);
		assertEquals(850.5, tracker.slot(0).cost, 0);
		assertEquals(1, tracker.slot(0).excluded);
		assertEquals(9, tracker.save().seen);

		// Typed here while an older answer is on its way: what was typed wins and is sent afterwards.
		site.slow = true;
		now += 301_000;
		link.tick(now);
		link.setCost(uid, null);
		link.setExcluded(uid, false);
		site.slow = false;
		site.waiting.remove(0).run();
		assertNull(tracker.slot(0).cost);
		assertEquals(0, tracker.slot(0).excluded);
		site.sales = "[]";
		tick();
		assertEquals("this is how it is told to forget it", -1, last().get("coste").getAsDouble(), 0);
	}
}
