package com.zsilencege;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import okhttp3.OkHttpClient;
import org.junit.Test;

public class CalcTest
{
	private static final int BAR = 2361;
	private static final int LOBSTER = 379;
	private static final long T = 1_800_000_000_000L;

	private static Offer offer(boolean buy, int id, int filled, double price, long time)
	{
		Offer o = new Offer();
		o.uid = "u" + time;
		o.name = "Item " + id;
		o.itemId = id;
		o.buy = buy ? 1 : 0;
		o.total = 100_000;
		o.filled = filled;
		o.coins = Math.round(filled * price);
		o.price = Math.round(price);
		o.placed = time;
		o.firstFill = time;
		o.updated = time;
		return o;
	}

	@Test
	public void tax()
	{
		assertEquals(0, Calc.tax(49, BAR));
		assertEquals(1, Calc.tax(50, BAR));
		assertEquals(48, Calc.tax(2404, BAR));
		assertEquals(5_000_000, Calc.tax(2_000_000_000L, BAR));
		assertEquals(0, Calc.tax(5000, LOBSTER));
	}

	@Test
	public void breakEvenIsTheLowestPriceThatDoesNotLose()
	{
		for (long cost : new long[]{1, 49, 50, 51, 100, 2371, 123_456, 249_999_999, 250_000_000, 300_000_000, 2_000_000_000L})
		{
			long v = Calc.breakEven(cost, BAR);
			assertTrue(Calc.afterTax(v, BAR) >= cost);
			assertTrue(cost == 1 || Calc.afterTax(v - 1, BAR) < cost);
		}
		assertEquals(5000, Calc.breakEven(5000, LOBSTER));
	}

	/** Real prices worked out by the website: the plugin has to say the same. */
	@Test
	public void sameNumbersAsTheWebsite() throws Exception
	{
		JsonObject web;
		try (Reader r = new InputStreamReader(getClass().getResourceAsStream("web.json"), StandardCharsets.UTF_8))
		{
			web = new Gson().fromJson(r, JsonObject.class);
		}
		Prices p = new Prices(new OkHttpClient(), new Gson());
		p.readNames(web.get("mapping"));
		p.readLatest(web.get("latest"));
		p.readAverages(web.get("hour"), true);
		p.readAverages(web.get("day"), false);
		int compared = 0;
		for (JsonElement e : web.getAsJsonArray("expected"))
		{
			JsonObject x = e.getAsJsonObject();
			Item o = p.get(x.get("id").getAsInt());
			Calc.Flip f = Calc.flip(o, web.get("capital").getAsLong(), 0);
			assertEquals(o.name, x.get("ok").getAsBoolean(), Calc.isReliable(o, web.get("now").getAsLong()));
			if (x.get("e").isJsonNull())
			{
				assertNull(o.name, f);
				continue;
			}
			JsonArray v = x.getAsJsonArray("e");
			assertEquals(o.name, v.get(0).getAsLong(), f.buy);
			assertEquals(o.name, v.get(1).getAsLong(), f.sell);
			assertEquals(o.name, v.get(2).getAsLong(), f.tax);
			assertEquals(o.name, v.get(3).getAsLong(), f.each);
			assertEquals(o.name, v.get(4).getAsInt(), f.quantity);
			compared++;
		}
		assertTrue(compared > 150);

		List<Calc.Flip> best = Calc.bestFlips(p.all(), 1_000_000, false, new Ledger(Collections.emptyList()), web.get("now").getAsLong() * 1000, 10);
		assertFalse(best.isEmpty());
		assertTrue(best.size() <= 10);
		for (int i = 0; i < best.size(); i++)
		{
			assertFalse(best.get(i).item.members);
			assertTrue(best.get(i).quantity * best.get(i).buy <= 1_000_000);
			assertTrue(i == 0 || best.get(i - 1).total() >= best.get(i).total());
		}
	}

	@Test
	public void oldPricesNeverReplaceNewOnes()
	{
		Prices p = new Prices(new OkHttpClient(), new Gson());
		p.readLatest(new Gson().fromJson("{\"data\":{\"2\":{\"high\":10,\"highTime\":100,\"low\":null,\"lowTime\":null}}}", JsonElement.class));
		Item before = p.get(2);
		p.readLatest(new Gson().fromJson("{\"data\":{\"2\":{\"high\":99,\"highTime\":90,\"low\":8,\"lowTime\":95}}}", JsonElement.class));
		assertEquals(10, p.get(2).high);
		assertEquals(8, p.get(2).low);
		assertEquals("whoever was reading it still has the same one", 0, before.low);
		assertEquals(3600 * 9, Prices.lastPeriod(3600_000L * 10 + 5, 3600));
	}

	@Test
	public void profitInOrderOfPurchase()
	{
		Ledger l = new Ledger(Arrays.asList(
			offer(false, BAR, 150, 2404, T + 3), offer(true, BAR, 100, 2000, T + 1), offer(true, BAR, 100, 2100, T + 2),
			offer(false, 555, 10, 5, T + 4)));
		assertEquals(2, l.trades.size());
		assertEquals((2404 - 48 - 2000) * 100L, l.trades.get(0).profit());
		assertEquals((2404 - 48 - 2100) * 50L, l.trades.get(1).profit());
		assertEquals(50, l.holdings.get(BAR).quantity);
		assertEquals(2100, l.holdings.get(BAR).average(), 0.001);
	}

	@Test
	public void soldWithoutHavingBoughtIt()
	{
		Offer ruby = offer(false, 1619, 3, 983, T);
		Ledger l = new Ledger(Arrays.asList(ruby));
		assertTrue(l.trades.isEmpty());
		assertEquals(3, l.unknown.get(0).quantity);
		assertEquals((983 - 19) * 3, l.unknown.get(0).received());
		ruby.cost = 900d;
		l = new Ledger(Arrays.asList(ruby));
		assertTrue(l.unknown.isEmpty());
		assertTrue(l.trades.get(0).typed);
		assertEquals((983 - 19 - 900) * 3, l.trades.get(0).profit());
		ruby.cost = 0d;
		assertEquals((983 - 19) * 3, new Ledger(Arrays.asList(ruby)).trades.get(0).profit());

		// Only part of it was bought with the plugin on: the cost typed is for the rest.
		ruby.cost = 900d;
		l = new Ledger(Arrays.asList(offer(true, 1619, 1, 800, T - 1), ruby));
		assertEquals((983 - 19 - 800) + (983 - 19 - 900) * 2, l.trades.stream().mapToLong(Ledger.Trade::profit).sum());

		// Left out: it does not count, but what was bought for it is gone.
		ruby.excluded = 1;
		l = new Ledger(Arrays.asList(offer(true, 1619, 5, 800, T - 1), ruby));
		assertTrue(l.trades.isEmpty() && l.unknown.isEmpty());
		assertEquals(3, l.excluded.get(0).quantity);
		assertEquals(2, l.holdings.get(1619).quantity);
	}

	@Test
	public void anotherCharacterOnlyAddsItsProfit()
	{
		Ledger mine = new Ledger(Arrays.asList(offer(true, BAR, 10, 2000, T)));
		Offer bought = offer(true, LOBSTER, 10, 100, T + 1);
		Offer sold = offer(false, LOBSTER, 10, 150, T + 2);
		Offer bar = offer(false, BAR, 10, 2400, T + 3);
		bought.character = sold.character = bar.character = "other";
		Ledger both = Ledger.together(mine, Arrays.asList(bought, sold, bar));
		assertEquals(500, both.trades.stream().mapToLong(Ledger.Trade::profit).sum());
		assertEquals("its sale does not use up what this one bought", 10, both.holdings.get(BAR).quantity);
	}

	@Test
	public void whatAnOfferWillLeave()
	{
		Item o = new Item();
		o.high = 2500;
		Offer sell = offer(false, BAR, 0, 0, T);
		sell.price = 2404;
		sell.total = 10;
		assertNull(Calc.expected(sell, o, null));
		assertEquals((2404 - 48 - 2000) * 10L, (long) Calc.expected(sell, o, 2000d));
		assertEquals((2404 - 48) * 10L, (long) Calc.expected(sell, null, 0d));
		Offer buy = offer(true, BAR, 0, 0, T);
		buy.price = 2000;
		buy.total = 10;
		assertEquals((2500 - 50 - 2000) * 10L, (long) Calc.expected(buy, o, null));
		assertNull(Calc.expected(buy, null, null));
		buy.finished = 1;
		assertNull("cancelled with nothing bought", Calc.expected(buy, o, null));
		buy.filled = 4;
		buy.coins = 1990 * 4;
		assertEquals("cancelled halfway: what was really paid", (2500 - 50 - 1990) * 4L, (long) Calc.expected(buy, o, null));
	}

	@Test
	public void whatIsBeingSoldCost()
	{
		Offer sell = offer(false, BAR, 10, 2404, T + 1);
		sell.finished = 1;
		Ledger l = new Ledger(Arrays.asList(offer(true, BAR, 10, 2000, T), sell));
		assertTrue(l.holdings.isEmpty());
		assertEquals("all sold: it is what those units cost", 2000, l.costOf(sell), 0);
		sell.finished = 0;
		sell.total = 20;
		assertNull("half of it was not bought here", l.costOf(sell));
		l = new Ledger(Arrays.asList(offer(true, BAR, 10, 2000, T), offer(true, BAR, 30, 2200, T), sell));
		assertEquals(2100, l.costOf(sell), 0);
		assertNull(new Ledger(Arrays.asList(sell)).costOf(sell));
	}

	@Test
	public void finishedWithRuneLiteClosed()
	{
		Offer begun = offer(true, BAR, 40, 2000, T);
		begun.total = 100;
		begun.finished = 1;
		OfferTracker t = new OfferTracker("abc", null);
		for (int i = 0; i < 2; i++)
		{
			GeHistory h = new GeHistory();
			h.read("Bought:", 0, 0);
			h.read(null, BAR, 100);
			h.read("200,000 coins<br>= 2,000 each", 0, 0);
			List<Offer> known = new java.util.ArrayList<>(t.all());
			known.add(begun);
			List<GeHistory.Entry> l = h.missing(known, T + 9000);
			assertEquals("only the rest, and only once", i == 0 ? 1 : 0, l.size());
			if (i == 0)
			{
				assertEquals(60, l.get(0).quantity);
				assertEquals(120_000, l.get(0).coins);
				t.add(l.get(0), "Adamantite bar");
			}
		}
	}

	@Test
	public void historyOfTheGame()
	{
		GeHistory h = new GeHistory();
		String[][] rows = {
			{"Sold:", "1619", "3", "<col=ffb83f>2,892 coins</col><br><col=9f9f9f>(2,949 - 57)</col><br>= 964 each"},
			{"Bought:", "2361", "100", "200,000 coins<br>= 2,000 each"},
			{"Sold:", "379", "1", "150 coins"},
			{"Bought:", "2361", "100", "200,000 coins<br>= 2,000 each"}};
		for (String[] r : rows)
		{
			h.read("", 0, 0);
			h.read(r[0], 0, 0);
			h.read("Some name", 0, 0);
			h.read(null, Integer.parseInt(r[1]), Integer.parseInt(r[2]));
			h.read(r[3], 0, 0);
		}
		Offer ruby = offer(false, 1619, 3, 983, T);
		Offer bar = offer(true, BAR, 100, 2000, T - 5000);
		List<GeHistory.Entry> l = h.missing(Arrays.asList(bar, ruby), T + 60_000);
		assertEquals("each known offer explains one row only", 2, l.size());
		assertEquals(LOBSTER, l.get(0).itemId);
		assertFalse(l.get(0).buy);
		assertEquals(150, l.get(0).coins);
		assertEquals(T - 6000, l.get(0).time);
		assertTrue(l.get(1).buy);
		assertTrue(l.get(1).time < l.get(0).time);
		assertEquals("nothing known: all of them are new", 4, h.missing(Collections.emptyList(), T).size());

		OfferTracker t = new OfferTracker("abc", null);
		h.missing(Collections.emptyList(), T).forEach(e -> t.add(e, "x"));
		assertTrue("once added they are not offered again", h.missing(t.all(), T).isEmpty());
		assertTrue(t.all().stream().allMatch(o -> OfferTracker.valid(o) && o.dirty && o.isFinished()));
	}

	@Test
	public void buyLimitResetsFourHoursAfterTheFirstBuy()
	{
		long h = 3600_000L;
		Ledger l = new Ledger(Arrays.asList(offer(true, BAR, 100, 5, T), offer(true, BAR, 50, 5, T + 3 * h)));
		assertEquals(150, l.limitUsed(BAR, T + 3 * h + 1));
		assertEquals(0, l.limitUsed(BAR, T + 4 * h));
		assertEquals(0, l.limitUsed(1, T));
		assertEquals(h - 1, l.limitResetsIn(BAR, T + 3 * h + 1));
		assertEquals(0, l.limitResetsIn(BAR, T + 4 * h));
	}

	@Test
	public void adviceForEachSlot()
	{
		Item o = new Item();
		o.id = BAR;
		o.low = 2403;
		o.high = 2600;
		o.lowTime = o.highTime = T / 1000 + 60;
		long now = T + 120_000;
		Offer buy = offer(true, BAR, 0, 0, T);
		buy.price = 2371;
		Calc.SlotAdvice a = Calc.advise(buy, o, null, null, now);
		assertEquals(Calc.Advice.MOVE, a.advice);
		assertEquals(2404, a.newPrice);
		buy.price = 2403;
		assertEquals(Calc.Advice.WAIT, Calc.advise(buy, o, null, null, now).advice);
		buy.price = 2371;
		o.high = 2410;
		assertEquals(Calc.Advice.NO_PROFIT, Calc.advise(buy, o, null, null, now).advice);
		o.lowTime = T / 1000 - 5;
		assertEquals("a trade from before says nothing", Calc.Advice.WAIT, Calc.advise(buy, o, null, null, now).advice);
		buy.late = true;
		assertEquals(Calc.Advice.NO_PROFIT, Calc.advise(buy, o, null, null, now).advice);
		assertEquals(Calc.Advice.UNKNOWN, Calc.advise(buy, o, null, null, now + 3 * 3600_000L).advice);
		assertEquals(Calc.Advice.UNKNOWN, Calc.advise(buy, null, null, null, now).advice);

		Offer sell = offer(false, BAR, 0, 0, T);
		sell.price = 2500;
		a = Calc.advise(sell, o, null, 2300d, now);
		assertEquals(Calc.Advice.MOVE, a.advice);
		assertEquals(2409, a.newPrice);
		assertEquals(Calc.Advice.NO_PROFIT, Calc.advise(sell, o, null, 2400d, now).advice);
		sell.finished = 1;
		assertEquals(Calc.Advice.COLLECT, Calc.advise(sell, o, null, null, now).advice);
	}

	@Test
	public void highAlchemy()
	{
		Item nature = new Item();
		nature.id = Calc.NATURE_RUNE;
		nature.low = 110;
		Item o = new Item();
		o.id = 1123;
		o.alch = 9984;
		o.limit = 125;
		o.low = 9375;
		o.high = 9393;
		o.lowTime = o.highTime = T / 1000 + 60;
		o.hour = new Item.Average();
		o.hour.low = 9300;
		o.hour.high = 9400;
		o.hour.lowVolume = o.hour.highVolume = 2000;
		Calc.Alch a = Calc.alch(o, nature, 1_000_000, 25);
		assertEquals(9984 - 110 - 9375, a.each);
		assertEquals(9874, a.most());
		assertEquals("what is left of the limit", 100, a.quantity);
		assertEquals("money for the runes too", 10, Calc.alch(o, nature, 10 * (9375 + 110), 0).quantity);
		assertNull("no price for the rune", Calc.alch(o, null, 1_000_000, 0));

		OfferHelp h = new OfferHelp(o.id, "Adamant platebody", true, false, o, nature, new Ledger(Collections.emptyList()), 1_000_000, 9400, T + 120_000, null, true);
		assertTrue(h.toAlch());
		assertEquals("at the price written in the game", Long.valueOf(9874 - 9400), h.eachTyped());
		assertEquals(105, h.quantity());
		assertTrue("reselling it loses", h.each() < 0);
		assertFalse(new OfferHelp(o.id, "", false, false, o, nature, new Ledger(Collections.emptyList()), 1_000_000, 0, T, null, true).toAlch());
		assertEquals("the most that can be paid", 9874, h.limit());
		assertEquals("without the level it is for reselling", Offer.RESELL, new OfferHelp(o.id, "Adamant platebody", true, false, o, nature, new Ledger(Collections.emptyList()), 1_000_000, 0, T, null, false).purpose);
		assertEquals("no coins known", 0, new OfferHelp(o.id, "Adamant platebody", true, false, o, nature, new Ledger(Collections.emptyList()), 0, 9400, T, null, true).quantity());
		assertEquals("nothing written: what there is", 500, Calc.money(-1, 500, false));
		assertEquals("the bank may have more", 1000, Calc.money(1000, 0, false));
		assertEquals("no more than there is", 500, Calc.money(1000, 500, true));
		assertEquals("no more than what was written", 1000, Calc.money(1000, 5000, true));
		OfferHelp keep = new OfferHelp(o.id, "Adamant platebody", true, false, o, nature, new Ledger(Collections.emptyList()), 1_000_000, 9400, T, Offer.KEEP, true);
		assertEquals("only the player knows how many", 0, keep.quantity());
		assertEquals(0, keep.limit());
		assertNull(keep.eachTyped());

		// Raising the price leaves nothing when reselling, but it does with High Alchemy, and it does not matter in what is to be kept.
		Offer buy = offer(true, o.id, 0, 0, T);
		buy.price = 9300;
		buy.total = 10;
		assertEquals(Calc.Advice.NO_PROFIT, Calc.advise(buy, o, nature, null, T + 120_000).advice);
		buy.purpose = Offer.KEEP;
		assertEquals(Calc.Advice.MOVE, Calc.advise(buy, o, nature, null, T + 120_000).advice);
		buy.purpose = Offer.ALCH;
		assertEquals(Calc.Advice.MOVE, Calc.advise(buy, o, nature, null, T + 120_000).advice);
		assertEquals(Long.valueOf(5740), Calc.expectedAlch(buy, o, nature));
		o.alch = 9400;
		assertEquals(Calc.Advice.NO_PROFIT, Calc.advise(buy, o, nature, null, T + 120_000).advice);
		o.alch = 0;
		assertNull(Calc.alch(o, nature, 1_000_000, 0));
	}

	/** The same example as "plugin: para qué es cada compra" on the website. */
	@Test
	public void whatEachBuyIsFor()
	{
		Offer keep = offer(true, BAR, 10, 2000, T);
		keep.purpose = Offer.KEEP;
		Offer alch = offer(true, BAR, 10, 2100, T + 1);
		alch.purpose = Offer.ALCH;
		Offer resell = offer(true, BAR, 10, 2200, T + 2);
		Offer sell = offer(false, BAR, 15, 2400, T + 10);
		Ledger l = new Ledger(Arrays.asList(keep, alch, resell, sell));
		assertEquals(2, l.trades.size());
		assertEquals("first what was to be resold", 2200, l.trades.get(0).buy, 0);
		assertEquals(2100, l.trades.get(1).buy, 0);
		assertEquals(5, l.holdings.get(BAR).quantity);
		assertEquals(2, l.stacks.size());

		alch.alchedFor = 2500d;
		alch.alchedAt = T + 20;
		l = new Ledger(Arrays.asList(keep, alch, resell, sell));
		Ledger.Trade last = l.trades.get(2);
		assertEquals(alch.uid, last.alched);
		assertEquals("no tax", 5 * 400, last.profit());
		assertEquals(5, last.quantity);
		assertEquals("only what is kept is left", 10, l.holdings.get(BAR).quantity);

		alch.alchedAt = T + 5;
		l = new Ledger(Arrays.asList(keep, alch, resell, sell));
		assertEquals("alched before the sale, so what was kept is what was sold", 5, l.holdings.get(BAR).quantity);
		assertEquals("it was bought all the same", 30, l.limitUsed(BAR, T + 20));
	}

	@Test
	public void howOftenAFlipWouldHaveWorked()
	{
		List<Prices.Point> day = new ArrayList<>();
		for (int i = 0; i < 24; i++)
		{
			Prices.Point p = new Prices.Point();
			p.time = i * 3600;
			p.low = i % 6 == 0 ? 100 : 105;
			p.high = i % 6 == 2 ? 120 : 110;
			day.add(p);
		}
		assertEquals(1, Calc.chance(day, 105, 110), 0);
		assertEquals(0, Calc.chance(day, 99, 110), 0);
		// It can be bought in hours 0, 6, 12 and 18 and sold two hours later: only starting then or an hour before.
		assertEquals(8 / 20d, Calc.chance(day, 100, 120), 0.1);
		assertNull(Calc.chance(day.subList(0, 10), 100, 120));
		assertNull(Calc.chance(null, 100, 120));
	}

	@Test
	public void bondsAreNotForReselling()
	{
		Item o = new Item();
		o.id = Calc.BOND;
		o.low = 10_000_000;
		o.high = 10_500_000;
		assertEquals(500_000 - 1_050_000, Calc.flip(o, 20_000_000, 0).each);
	}

	@Test
	public void summaryOfAChart()
	{
		assertNull(PriceChart.summary(null));
		Prices.Point a = new Prices.Point();
		a.high = 110;
		a.low = 100;
		Prices.Point b = new Prices.Point();
		b.low = 90;
		assertNull("nobody has bought", PriceChart.summary(Collections.singletonList(b)));
		PriceChart.Summary s = PriceChart.summary(Arrays.asList(a, b));
		assertEquals(90, s.lowest, 0);
		assertEquals(110, s.highest, 0);
		assertEquals(95, s.buy, 0);
		assertEquals(110, s.sell, 0);
	}

	@Test
	public void amounts()
	{
		assertEquals(500_000, Texts.parseAmount("500k"));
		assertEquals(1_500_000, Texts.parseAmount("1.5m"));
		assertEquals(1_500_000, Texts.parseAmount(" 1,5 M "));
		assertEquals(2_000_000, Texts.parseAmount("2.000.000"));
		assertEquals(2_000_000, Texts.parseAmount("2,000,000"));
		assertEquals(2_000_000_000, Texts.parseAmount("2b"));
		for (String s : new String[]{"", "hola", "-5", "1.5.k.", "99999999999999999999"})
		{
			assertEquals(-1, Texts.parseAmount(s));
		}
		assertEquals("2.404 gp", new Texts(true).gp(2404));
		assertEquals("+2,404 gp", new Texts(false).signed(2404));
	}

	@Test
	public void priceToTradeRightNow()
	{
		Item o = new Item();
		o.high = 1000;
		o.low = 980;
		o.highTime = o.lowTime = 1_800_000_000L;
		assertEquals(980, Calc.instantPrice(o, false, 995, o.lowTime + 60));
		assertEquals(1000, Calc.instantPrice(o, true, 985, o.lowTime + 60));
		assertEquals("no better than waiting", 0, Calc.instantPrice(o, false, 980, o.lowTime));
		assertEquals("too old", 0, Calc.instantPrice(o, false, 995, o.lowTime + 90_000));
		assertEquals("unknown", 0, Calc.instantPrice(new Item(), true, 0, 0));
	}

	@Test
	public void pastPrices()
	{
		List<Prices.Point> l = Prices.readSeries(new Gson().fromJson("{\"data\":[{\"timestamp\":1,\"avgHighPrice\":null,\"avgLowPrice\":null},"
			+ "{\"timestamp\":2,\"avgHighPrice\":110,\"avgLowPrice\":90},{\"timestamp\":3,\"avgHighPrice\":500,\"avgLowPrice\":null},"
			+ "{\"timestamp\":4,\"avgHighPrice\":112,\"avgLowPrice\":108}]}", JsonElement.class));
		assertEquals("moments without trades are left out", 3, l.size());
		assertEquals("only moments with both prices count", 0.1, PriceChart.change(l), 1e-9);
		assertNull(PriceChart.change(null));
		JsonArray many = new JsonArray();
		for (int i = 0; i < 288; i++)
		{
			JsonObject x = new JsonObject();
			x.addProperty("timestamp", i);
			x.addProperty("avgHighPrice", i % 5 == 0 ? 200 : 100);
			x.addProperty("highPriceVolume", i % 5 == 0 ? 1 : 99);
			many.add(x);
		}
		JsonObject day = new JsonObject();
		day.add("data", many);
		l = Prices.readSeries(day);
		assertEquals(58, l.size());
		assertEquals("one odd trade hardly shows", 100, l.get(0).high, 1);
		assertEquals(0, l.get(0).low, 0);
		assertEquals("up to the last moment", 287, l.get(57).time);
		assertNull(PriceChart.change(Prices.readSeries(new Gson().fromJson("{\"data\":[]}", JsonElement.class))));
	}

	@Test
	public void timesAndPercentages()
	{
		Texts es = new Texts(true);
		assertEquals("2 h 10 min", es.countdown(7_800));
		assertEquals("4 h", es.countdown(14_400));
		assertEquals("1 min", es.countdown(0));
		assertEquals("hace 3 d", es.ago(3 * 86_400));
		assertEquals("+1,2 %", es.percent(0.0123));
		assertEquals("-1.2%", new Texts(false).percent(-0.0123));
		assertEquals("0 %", es.percent(0));
		assertEquals("12,35m", es.axis(12_345_678));
	}

	@Test
	public void namesAreNeverShownAsHtml()
	{
		String name = "<html><b>x</b>";
		for (javax.swing.JComponent c : new javax.swing.JComponent[]{
			Ui.label(name, Ui.SMALL, Ui.SOFT), Ui.chip(name, Ui.SOFT), Ui.button(name, true, () -> {})})
		{
			assertNull(c.getClientProperty(javax.swing.plaf.basic.BasicHTML.propertyKey));
		}
	}
}
