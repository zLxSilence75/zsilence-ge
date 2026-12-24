package com.zsilencege;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import java.io.IOException;
import java.util.function.BiConsumer;
import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Singleton;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/** The requests to zsilence.com. Nothing is sent until the player presses "Connect". */
@Singleton
class SiteApi
{
	static final String SITE = "https://zsilence.com";
	/** Sent with every request of the plugin. */
	static final String USER_AGENT = "zSilence GE RuneLite plugin (+https://github.com/zLxSilence75/zsilence-ge)";
	static final int NO_CONNECTION = 0;
	private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");

	private final OkHttpClient http;
	private final Gson gson;
	private final String base;
	final String site;

	@Inject
	SiteApi(OkHttpClient http, Gson gson, @Named("developerMode") boolean developerMode)
	{
		this.http = http;
		this.gson = gson;
		// Only while developing: test against a local copy of the website.
		site = developerMode ? System.getProperty("zsilence.site", SITE) : SITE;
		base = (developerMode ? System.getProperty("zsilence.api", SITE + "/api") : SITE + "/api") + "/plugin";
	}

	/** The answer: HTTP status (0 without connection) and body (never null). Called from a network thread. */
	interface Answer extends BiConsumer<Integer, JsonObject>
	{
	}

	void requestCode(String key, Answer answer)
	{
		send("POST", "/codigo", key, new JsonObject(), answer);
	}

	void isLinked(String key, Answer answer)
	{
		send("GET", "/enlace", key, null, answer);
	}

	/** @param seen the last change already read, so the answer only brings what is newer */
	void sendOffers(String key, JsonArray offers, long seen, Answer answer)
	{
		JsonObject b = new JsonObject();
		b.add("movs", offers);
		b.addProperty("desde", seen);
		send("POST", "/movs", key, b, answer);
	}

	void setAlert(String key, String uid, boolean on, Answer answer)
	{
		JsonObject b = new JsonObject();
		b.addProperty("u", uid);
		b.addProperty("av", on);
		send("POST", "/oferta", key, b, answer);
	}

	void disconnect(String key, Answer answer)
	{
		send("DELETE", "", key, null, answer);
	}

	private void send(String method, String path, String key, JsonObject body, Answer answer)
	{
		Request request = new Request.Builder()
			.url(base + path)
			.header("User-Agent", USER_AGENT)
			.header("Authorization", "Bearer " + key)
			.method(method, body == null ? null : RequestBody.create(JSON, gson.toJson(body)))
			.build();
		http.newCall(request).enqueue(new Callback()
		{
			@Override
			public void onFailure(Call call, IOException e)
			{
				answer.accept(NO_CONNECTION, new JsonObject());
			}

			@Override
			public void onResponse(Call call, Response response)
			{
				int status = response.code();
				JsonObject json = null;
				try (Response r = response)
				{
					json = r.body() == null ? null : gson.fromJson(r.body().charStream(), JsonObject.class);
				}
				catch (JsonParseException e)
				{
					// Something in between answered with a web page: same as having no connection.
					status = NO_CONNECTION;
				}
				answer.accept(status, json == null ? new JsonObject() : json);
			}
		});
	}
}
