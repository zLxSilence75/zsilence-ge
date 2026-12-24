package com.zsilencege;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import javax.inject.Inject;
import javax.inject.Singleton;
import lombok.extern.slf4j.Slf4j;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** Live prices from the OSRS Wiki, for every item at once as they ask. */
@Slf4j
@Singleton
class Prices
{
	private static final String API = "https://prices.runescape.wiki/api/v2/osrs/";
	private static final String USER_AGENT = "zSilence GE RuneLite plugin (+https://zsilence.com)";
	private static final long MINUTE = 60_000L;
	private static final int MAX_SERIES = 60;
	private static final int MAX_POINTS = 60;

	/** How far back a chart goes. */
	enum Range
	{
		DAY("24h"), WEEK("7d"), MONTH("30d");

		private final String lookback;

		Range(String lookback)
		{
			this.lookback = lookback;
		}
	}

	/** Average prices at one moment, in seconds. A price of 0 means nobody traded. */
	static class Point
	{
		long time;
		double high;
		double low;
	}

	private static class Series
	{
		/** Null until it arrives. */
		List<Point> points;
		/** The same without joining any. */
		List<Point> all;
		long nextAsk;
	}

	private final OkHttpClient http;
	private final Gson gson;
	private final Map<Integer, Item> items = new ConcurrentHashMap<>();
	private volatile Runnable listener = () -> { };
	/** The charts seen lately. The oldest one is forgotten first. */
	private final Map<String, Series> series = new LinkedHashMap<String, Series>(16, 0.75f, true)
	{
		@Override
		protected boolean removeEldestEntry(Map.Entry<String, Series> eldest)
		{
			return size() > MAX_SERIES;
		}
	};

	private long nextNames;
	private long nextLatest;
	private long nextHour;
	private long nextDay;
	private long nextSingle;

	@Inject
	Prices(OkHttpClient http, Gson gson)
	{
		this.http = http;
		this.gson = gson;
	}

	/** Called whenever there are new prices, from a network thread. */
	void setListener(Runnable listener)
	{
		this.listener = listener;
	}

	Item get(int id)
	{
		return items.get(id);
	}

	Collection<Item> all()
	{
		return Collections.unmodifiableCollection(items.values());
	}

	/** Asks for whatever is out of date. Called every few seconds. */
	synchronized void refresh(long now)
	{
		if (now >= nextNames)
		{
			nextNames = now + 5 * MINUTE;
			get("mapping", j ->
			{
				readNames(j);
				synchronized (this)
				{
					nextNames = System.currentTimeMillis() + 24 * 60 * MINUTE;
				}
			});
		}
		if (now >= nextLatest)
		{
			nextLatest = now + MINUTE;
			get("latest", this::readLatest);
		}
		if (now >= nextHour)
		{
			nextHour = now + 5 * MINUTE;
			get("1h?timestamp=" + lastPeriod(now, 3600), j -> readAverages(j, true));
		}
		if (now >= nextDay)
		{
			nextDay = now + 30 * MINUTE;
			get("24h?timestamp=" + lastPeriod(now, 86400), j -> readAverages(j, false));
		}
	}

	/** The item being bought or sold right now deserves the newest price. */
	synchronized void refreshItem(int id, long now)
	{
		if (now >= nextSingle)
		{
			nextSingle = now + 15_000;
			get("latest?id=" + id, this::readLatest);
		}
	}

	/** Past prices of an item, oldest first. Null while they are on their way: the listener is called when they arrive. */
	synchronized List<Point> series(int id, Range range, long now)
	{
		Series s = series.computeIfAbsent(id + " " + range, k -> new Series());
		if (now >= s.nextAsk)
		{
			// If there is no answer it is asked again soon, but not on every repaint.
			s.nextAsk = now + MINUTE / 2;
			get("timeseries?id=" + id + "&lookback=" + range.lookback, j ->
			{
				List<Point> l = readSeries(j);
				List<Point> every = readSeries(j, Integer.MAX_VALUE);
				synchronized (this)
				{
					s.points = l;
					s.all = every;
					s.nextAsk = System.currentTimeMillis() + 5 * MINUTE;
				}
			});
		}
		return s.points;
	}

	/** Every moment of the last day, null until it arrives. */
	synchronized List<Point> day(int id, long now)
	{
		series(id, Range.DAY, now);
		return series.get(id + " " + Range.DAY).all;
	}

	static List<Point> readSeries(JsonElement json)
	{
		return readSeries(json, MAX_POINTS);
	}

	/** Joins neighbouring moments when there are too many to draw, so the line shows the trend instead of every odd trade. */
	private static List<Point> readSeries(JsonElement json, int max)
	{
		List<Point> l = new ArrayList<>();
		JsonElement data = json.getAsJsonObject().get("data");
		if (data == null || data.isJsonNull())
		{
			return l;
		}
		JsonArray all = data.getAsJsonArray();
		int group = Math.max(1, (int) Math.ceil((double) all.size() / max));
		for (int i = 0; i < all.size(); i += group)
		{
			Point p = new Point();
			double highs = 0;
			double lows = 0;
			for (int k = i; k < i + group && k < all.size(); k++)
			{
				JsonObject x = all.get(k).getAsJsonObject();
				p.time = (long) number(x, "timestamp");
				double high = number(x, "avgHighPrice");
				double low = number(x, "avgLowPrice");
				double highVolume = high > 0 ? Math.max(1, number(x, "highPriceVolume")) : 0;
				double lowVolume = low > 0 ? Math.max(1, number(x, "lowPriceVolume")) : 0;
				p.high += high * highVolume;
				p.low += low * lowVolume;
				highs += highVolume;
				lows += lowVolume;
			}
			p.high = highs == 0 ? 0 : p.high / highs;
			p.low = lows == 0 ? 0 : p.low / lows;
			if (highs + lows > 0 || max == Integer.MAX_VALUE)
			{
				l.add(p);
			}
		}
		return Collections.unmodifiableList(l);
	}

	/** Start of the last complete period. */
	static long lastPeriod(long now, int seconds)
	{
		return Math.floorDiv(now / 1000, seconds) * seconds - seconds;
	}

	/** Changes a copy, because others may be reading the item right now. */
	private void change(int id, Consumer<Item> what)
	{
		items.compute(id, (k, old) ->
		{
			Item o = old == null ? new Item() : old.copy();
			o.id = k;
			what.accept(o);
			return o;
		});
	}

	void readNames(JsonElement json)
	{
		JsonArray l = json.isJsonArray() ? json.getAsJsonArray() : json.getAsJsonObject().getAsJsonArray("data");
		for (JsonElement e : l)
		{
			JsonObject x = e.getAsJsonObject();
			change(x.get("id").getAsInt(), o ->
			{
				o.name = x.get("name").getAsString();
				o.members = x.has("members") && x.get("members").getAsBoolean();
				o.limit = (int) number(x, "limit");
				o.alch = (int) number(x, "highalch");
			});
		}
	}

	void readLatest(JsonElement json)
	{
		for (Map.Entry<String, JsonElement> e : json.getAsJsonObject().getAsJsonObject("data").entrySet())
		{
			JsonObject x = e.getValue().getAsJsonObject();
			long high = (long) number(x, "high");
			long highTime = (long) number(x, "highTime");
			long low = (long) number(x, "low");
			long lowTime = (long) number(x, "lowTime");
			change(Integer.parseInt(e.getKey()), o ->
			{
				// Never replace a price with an older one.
				if (high > 0 && highTime > o.highTime)
				{
					o.high = high;
					o.highTime = highTime;
				}
				if (low > 0 && lowTime > o.lowTime)
				{
					o.low = low;
					o.lowTime = lowTime;
				}
			});
		}
	}

	void readAverages(JsonElement json, boolean hour)
	{
		JsonObject data = json.getAsJsonObject().getAsJsonObject("data");
		if (data == null || data.size() == 0)
		{
			return;
		}
		for (Item o : items.values())
		{
			if (!data.has(String.valueOf(o.id)))
			{
				change(o.id, x -> set(x, hour, null));
			}
		}
		for (Map.Entry<String, JsonElement> e : data.entrySet())
		{
			JsonObject x = e.getValue().getAsJsonObject();
			Item.Average a = new Item.Average();
			a.high = number(x, "avgHighPrice");
			a.low = number(x, "avgLowPrice");
			a.highVolume = (long) number(x, "highPriceVolume");
			a.lowVolume = (long) number(x, "lowPriceVolume");
			change(Integer.parseInt(e.getKey()), o -> set(o, hour, a));
		}
	}

	private static void set(Item o, boolean hour, Item.Average a)
	{
		if (hour)
		{
			o.hour = a;
		}
		else
		{
			o.day = a;
		}
	}

	private static double number(JsonObject x, String key)
	{
		JsonElement e = x.get(key);
		return e == null || e.isJsonNull() ? 0 : e.getAsDouble();
	}

	private void get(String path, Consumer<JsonElement> reader)
	{
		Request request = new Request.Builder().url(API + path).header("User-Agent", USER_AGENT).build();
		http.newCall(request).enqueue(new Callback()
		{
			@Override
			public void onFailure(Call call, IOException e)
			{
				log.debug("Prices not available: {}", path, e);
			}

			@Override
			public void onResponse(Call call, Response response)
			{
				try (Response r = response)
				{
					if (!r.isSuccessful() || r.body() == null)
					{
						log.debug("Prices answered {}: {}", r.code(), path);
						return;
					}
					reader.accept(gson.fromJson(r.body().charStream(), JsonElement.class));
					listener.run();
				}
				catch (JsonParseException | IllegalStateException | ClassCastException | NumberFormatException | NullPointerException e)
				{
					log.debug("Unexpected prices: {}", path, e);
				}
			}
		});
	}
}
