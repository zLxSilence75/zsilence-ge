package com.zsilencege;

import com.google.common.hash.Hashing;
import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.google.inject.Provides;
import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.inject.Inject;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.FontID;
import net.runelite.api.GameState;
import net.runelite.api.GrandExchangeOffer;
import net.runelite.api.GrandExchangeOfferState;
import net.runelite.api.ItemContainer;
import net.runelite.api.Skill;
import net.runelite.api.WorldType;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.GrandExchangeSearched;
import net.runelite.api.events.VarClientIntChanged;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.VarClientID;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.JavaScriptCallback;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetPositionMode;
import net.runelite.api.widgets.WidgetSizeMode;
import net.runelite.api.widgets.WidgetTextAlignment;
import net.runelite.api.widgets.WidgetType;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.game.ItemManager;
import net.runelite.client.input.KeyManager;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.util.Filepath;
import net.runelite.client.util.HotkeyListener;
import net.runelite.client.util.ImageUtil;
import net.runelite.client.util.LinkBrowser;

@Slf4j
@PluginDescriptor(
	name = "zSilence GE",
	internalName = "zsilence-ge",
	description = "Grand Exchange offers, flips and profit, with alerts on your phone through zsilence.com",
	tags = {"ge", "grand exchange", "flipping", "flip", "merch", "profit", "tracker", "alerts", "prices"}
)
public class ZSilenceGePlugin extends Plugin
{
	/** Worlds with their own economy or whose progress is not kept. */
	private static final EnumSet<WorldType> OTHER_ECONOMY = EnumSet.of(WorldType.SEASONAL, WorldType.DEADMAN, WorldType.TOURNAMENT_WORLD,
		WorldType.BETA_WORLD, WorldType.FRESH_START_WORLD, WorldType.NOSAVE_MODE, WorldType.QUEST_SPEEDRUNNING);
	/** Right after logging in the slots arrive empty and fill up a moment later. */
	private static final int LOGIN_TICKS = 3;
	private static final int LOGIN_TICKS_IF_EMPTY = 10;
	/** Values of MESLAYERMODE while the chat box asks for a number: quantities, and prices, which can be above 2^31. */
	private static final int NUMBER_INPUT = 7;
	private static final int LONG_NUMBER_INPUT = 30;
	private static final int PLATINUM_VALUE = 1000;
	/** From this price on, a third suggestion does not fit in the line. */
	private static final long MAX_THREE = 1_000_000;
	private static final String FAVORITES_SEARCH = "1";
	private static final int BROWN = 0x7a4a00;
	private static final int WHITE = 0xffffff;

	@Inject
	private Client client;
	@Inject
	private ClientThread clientThread;
	@Inject
	private ClientToolbar clientToolbar;
	@Inject
	private ConfigManager configManager;
	@Inject
	private ZSilenceGeConfig config;
	@Inject
	private ItemManager itemManager;
	@Inject
	private ScheduledExecutorService executor;
	@Inject
	private Gson gson;
	@Inject
	private Prices prices;
	@Inject
	private SiteApi api;
	@Inject
	private OverlayManager overlayManager;
	@Inject
	private SlotOverlay slotOverlay;
	@Inject
	private KeyManager keyManager;

	private Filepath directory;
	private ZSilenceGePanel panel;
	private NavigationButton button;
	private ScheduledFuture<?> timer;
	private volatile Texts texts;
	private final HotkeyListener suggestKey = new HotkeyListener(() -> config.suggestKey())
	{
		@Override
		public void hotkeyPressed()
		{
			clientThread.invokeLater(() -> fillIn(suggested()));
		}
	};

	// Everything below is only used from the client thread.
	private SiteLink link;
	private OfferTracker tracker;
	private Ledger ledger;
	/** The offers of the other characters of this computer. */
	private List<Offer> otherCharacters;
	/** With those offers too. Null if there are none. */
	private Ledger everyone;
	private List<View.Missing> missing;
	private long session;
	private int ticksLoggedIn;
	/** The slots have not been read since logging in: whatever changed, changed while we were away. */
	private boolean firstLook;
	private long coins;
	/** Coins in the bank when it was last seen, -1 if it has not been opened since logging in. */
	private long bank;
	/** The offer being set up, or the last one that was. */
	private boolean settingUp;
	private int setupItem;
	private boolean setupBuying;
	private long setupPrice;
	private boolean setupAlert;
	/** What the player says the buy being set up is for, null if nothing. */
	private Integer setupPurpose;
	/** What the last buy that was set up is for, once decided. */
	private int offerPurpose;
	private final List<Widget> suggestions = new ArrayList<>();

	@Provides
	ZSilenceGeConfig provideConfig(ConfigManager manager)
	{
		return manager.getConfig(ZSilenceGeConfig.class);
	}

	@Override
	protected void startUp() throws Exception
	{
		directory = getPluginDirectory();
		texts = new Texts(config.language() == ZSilenceGeConfig.Language.SPANISH);
		tracker = null;
		ledger = new Ledger(new ArrayList<>());
		otherCharacters = new ArrayList<>();
		everyone = null;
		missing = new ArrayList<>();
		session = System.currentTimeMillis();
		firstLook = true;
		ticksLoggedIn = 0;
		bank = -1;
		settingUp = false;
		setupItem = 0;
		link = new SiteLink(api, gson, new SavedSettings(), clientThread::invokeLater, LinkBrowser::browse, this::offersChanged, this::save);

		ZSilenceGePanel p = new ZSilenceGePanel(new PanelActions(), prices, this::putIcon, texts, config.capital(), config.favorites());
		panel = p;
		button = NavigationButton.builder()
			.tooltip("zSilence GE")
			.icon(ImageUtil.loadImageResource(ZSilenceGePlugin.class, "panel_icon.png"))
			.priority(6)
			.panel(p)
			.build();
		clientToolbar.addNavigation(button);
		overlayManager.add(slotOverlay);
		keyManager.registerKeyListener(suggestKey);
		prices.setListener(() ->
		{
			SwingUtilities.invokeLater(p::refresh);
			clientThread.invokeLater(this::refreshHelp);
		});
		timer = executor.scheduleWithFixedDelay(() -> clientThread.invokeLater(this::everyFewSeconds), 1, 5, TimeUnit.SECONDS);
		clientThread.invokeLater(this::updatePanel);
	}

	@Override
	protected void shutDown()
	{
		timer.cancel(false);
		prices.setListener(() -> { });
		clientToolbar.removeNavigation(button);
		overlayManager.remove(slotOverlay);
		keyManager.unregisterKeyListener(suggestKey);
		clientThread.invokeLater(this::hideSuggestions);
	}

	Texts texts()
	{
		return texts;
	}

	/** Only from the client thread. */
	Offer offerIn(int slot)
	{
		return tracker == null || firstLook ? null : tracker.slot(slot);
	}

	/** What to do with an offer. Only from the client thread. */
	Calc.SlotAdvice advise(Offer o, long now)
	{
		return Calc.advise(o, prices.get(o.itemId), prices.get(Calc.NATURE_RUNE), ledger.costOf(o), now);
	}

	private void putIcon(int itemId, JLabel label)
	{
		itemManager.getImage(itemId).addTo(label);
	}

	private void everyFewSeconds()
	{
		long now = System.currentTimeMillis();
		boolean playing = client.getGameState() == GameState.LOGGED_IN || client.getGameState() == GameState.LOADING;
		if (playing)
		{
			prices.refresh(now);
		}
		link.setWatching(playing && panel.isOpen(), now);
		link.tick(now);
	}

	@Subscribe
	public void onConfigChanged(ConfigChanged e)
	{
		if (ZSilenceGeConfig.GROUP.equals(e.getGroup()) && "language".equals(e.getKey()))
		{
			texts = new Texts(config.language() == ZSilenceGeConfig.Language.SPANISH);
			SwingUtilities.invokeLater(() -> panel.setTexts(texts));
		}
	}

	// ---------- Reading the slots ----------

	@Subscribe
	public void onGameStateChanged(GameStateChanged e)
	{
		if (e.getGameState() != GameState.LOGGED_IN && e.getGameState() != GameState.LOADING)
		{
			firstLook = true;
			ticksLoggedIn = 0;
			bank = -1;
			if (settingUp)
			{
				settingUp = false;
				updatePanel();
			}
		}
	}

	@Subscribe
	public void onGameTick(GameTick e)
	{
		ticksLoggedIn++;
		if (ticksLoggedIn >= LOGIN_TICKS && client.getAccountHash() != -1 && isNormalWorld())
		{
			readSlots();
		}
		readSetup();
		readHistory();
	}

	private boolean isNormalWorld()
	{
		return client.getWorldType().stream().noneMatch(OTHER_ECONOMY::contains);
	}

	private void readSlots()
	{
		GrandExchangeOffer[] offers = client.getGrandExchangeOffers();
		if (offers == null)
		{
			return;
		}
		boolean show = false;
		if (firstLook)
		{
			String character = characterId(client.getAccountHash());
			if (tracker == null || !tracker.character.equals(character))
			{
				tracker = new OfferTracker(character, load(character));
				link.setTracker(tracker);
				loadOthers(character);
				show = true;
			}
			boolean empty = Arrays.stream(offers).allMatch(o -> o == null || o.getState() == GrandExchangeOfferState.EMPTY);
			if (empty && tracker.hasLiveOffers() && ticksLoggedIn < LOGIN_TICKS_IF_EMPTY)
			{
				return;
			}
		}

		long now = System.currentTimeMillis();
		boolean changed = false;
		for (int i = 0; i < OfferTracker.SLOTS && i < offers.length; i++)
		{
			if (offers[i] != null)
			{
				changed |= readSlot(i, offers[i], now);
			}
		}
		firstLook = false;
		if (changed)
		{
			save();
		}
		if (changed || show)
		{
			offersChanged();
		}
	}

	private boolean readSlot(int slot, GrandExchangeOffer o, long now)
	{
		boolean buying = o.getState() == GrandExchangeOfferState.BUYING || o.getState() == GrandExchangeOfferState.BOUGHT;
		boolean chosen = o.getItemId() == setupItem && buying == setupBuying;
		boolean alert = !firstLook && (chosen ? setupAlert : config.alertByDefault());
		return tracker.update(slot, o.getState(), o.getItemId(), itemName(o.getItemId()), o.getTotalQuantity(), o.getPrice(),
			o.getQuantitySold(), o.getSpent(), now, firstLook, alert, !firstLook && chosen ? offerPurpose : Offer.RESELL);
	}

	/** While its history window is open, looks for trades made when RuneLite was closed. */
	private void readHistory()
	{
		Widget list = client.getWidget(InterfaceID.GeHistory.LIST);
		List<View.Missing> l = new ArrayList<>();
		if (tracker != null && !firstLook && list != null && !list.isHidden() && list.getDynamicChildren() != null)
		{
			GeHistory history = new GeHistory();
			for (Widget w : list.getDynamicChildren())
			{
				history.read(w.getText(), w.getItemId() > 0 ? itemManager.canonicalize(w.getItemId()) : 0, w.getItemQuantity());
			}
			for (GeHistory.Entry e : history.missing(tracker.all(), System.currentTimeMillis()))
			{
				View.Missing m = new View.Missing();
				m.entry = e;
				m.name = itemName(e.itemId);
				l.add(m);
			}
		}
		boolean same = l.size() == missing.size();
		for (int i = 0; same && i < l.size(); i++)
		{
			same = l.get(i).entry.sameAs(missing.get(i).entry);
		}
		if (!same)
		{
			missing = l;
			updatePanel();
		}
	}

	/** Typing 1 in the search of the Grand Exchange lists the favourites. */
	@Subscribe
	public void onGrandExchangeSearched(GrandExchangeSearched e)
	{
		List<Integer> ids = Stream.of(config.favorites().split(",")).filter(s -> s.matches("\\d{1,9}")).map(Integer::valueOf).collect(Collectors.toList());
		if (e.isConsumed() || !config.searchFavorites() || ids.isEmpty() || !FAVORITES_SEARCH.equals(client.getVarcStrValue(VarClientID.MESLAYERINPUT)))
		{
			return;
		}
		short[] found = new short[ids.size()];
		for (int i = 0; i < found.length; i++)
		{
			found[i] = ids.get(i).shortValue();
		}
		client.setGeSearchResultIndex(0);
		client.setGeSearchResultCount(found.length);
		client.setGeSearchResultIds(found);
		e.consume();
	}

	/** Tells one character from another without revealing which one it is. */
	private static String characterId(long accountHash)
	{
		return Hashing.sha256().hashString("zsilence-ge " + accountHash, StandardCharsets.UTF_8).toString().substring(0, 12);
	}

	/** The name on the Wiki, which is the one used on the website, or else the one in the game. */
	private String itemName(int id)
	{
		if (id <= 0)
		{
			return "";
		}
		Item known = prices.get(id);
		return known != null && known.name != null ? known.name : itemManager.getItemComposition(id).getName();
	}

	// ---------- Setting up an offer ----------

	private void readSetup()
	{
		Widget setup = client.getWidget(InterfaceID.GeOffers.SETUP);
		int item = setup == null || setup.isHidden() || !isNormalWorld() ? 0 : Math.max(0, client.getVarpValue(VarPlayerID.TRADINGPOST_SEARCH));
		boolean buying = client.getVarbitValue(VarbitID.GE_NEWOFFER_TYPE) == 0;
		boolean open = item != 0;
		long price = open ? Math.max(0, client.getVarpLongValue(VarPlayerID.GE_NEWOFFER_PRICE)) : 0;
		boolean bankSeen = bank >= 0;
		long money = countCoins();
		if (open == settingUp && money == coins && bankSeen == bank >= 0 && (!open || (item == setupItem && buying == setupBuying && price == setupPrice)))
		{
			return;
		}
		boolean opened = open && !settingUp;
		if (open && (opened || item != setupItem || buying != setupBuying))
		{
			// What was chosen for the previous offer is kept until here, because its slot fills up after this window closes.
			setupItem = item;
			setupBuying = buying;
			setupAlert = config.alertByDefault();
			setupPurpose = null;
			prices.refreshItem(item, System.currentTimeMillis());
		}
		settingUp = open;
		setupPrice = price;
		coins = money;
		updatePanel();
		if (opened && config.openOnOffer())
		{
			SwingUtilities.invokeLater(() -> clientToolbar.openPanel(button));
		}
	}

	/** The Grand Exchange takes from the bank the coins that are not in the inventory. */
	private long countCoins()
	{
		ItemContainer opened = client.getItemContainer(InventoryID.BANK);
		if (opened != null)
		{
			bank = coinsIn(opened);
		}
		return coinsIn(client.getItemContainer(InventoryID.INV)) + Math.max(0, bank);
	}

	private static long coinsIn(ItemContainer c)
	{
		return c == null ? 0 : c.count(ItemID.COINS) + (long) c.count(ItemID.PLATINUM) * PLATINUM_VALUE;
	}

	private OfferHelp help()
	{
		if (!settingUp)
		{
			return null;
		}
		long money = Calc.money(Texts.parseAmount(config.capital()), coins, bank >= 0);
		OfferHelp h = new OfferHelp(setupItem, itemName(setupItem), setupBuying, setupAlert, prices.get(setupItem), prices.get(Calc.NATURE_RUNE), ledger, money, setupPrice, System.currentTimeMillis(),
			setupPurpose, client.getRealSkillLevel(Skill.MAGIC) >= Calc.ALCH_LEVEL);
		offerPurpose = h.purpose;
		return h;
	}

	private void refreshHelp()
	{
		if (settingUp)
		{
			updatePanel();
		}
	}

	/** The game asks for a number: show the suggestions. Nothing is filled in unless the player clicks one. */
	@Subscribe
	public void onVarClientIntChanged(VarClientIntChanged e)
	{
		if (e.getIndex() == VarClientID.MESLAYERMODE)
		{
			hideSuggestions();
			// The question is written just after the box opens.
			clientThread.invokeLater(this::showSuggestions);
		}
	}

	private boolean asksForNumber()
	{
		int mode = client.getVarcIntValue(VarClientID.MESLAYERMODE);
		return mode == NUMBER_INPUT || mode == LONG_NUMBER_INPUT;
	}

	private void hideSuggestions()
	{
		suggestions.forEach(w -> w.setHidden(true));
		suggestions.clear();
	}

	private void showSuggestions()
	{
		Widget box = client.getWidget(InterfaceID.Chatbox.MES_LAYER);
		Widget question = client.getWidget(InterfaceID.Chatbox.MES_TEXT);
		OfferHelp h = help();
		long value = suggested();
		if (!suggestions.isEmpty() || !config.suggestInChat() || h == null || box == null || value <= 0)
		{
			return;
		}
		boolean price = asksForPrice(question);
		Texts x = texts;
		if (!price)
		{
			suggest(box, x.t("Set quantity: ", "Poner cantidad: ") + x.n(value) + "  (zSilence GE)", value, 0, 1);
			return;
		}
		Map<String, Long> l = new LinkedHashMap<>();
		l.put(x.t("Suggested: ", "Recomendado: "), value);
		if (h.instant > 0)
		{
			l.put(h.buying ? x.t("Buy now: ", "Comprar ya: ") : x.t("Sell now: ", "Vender ya: "), h.instant);
		}
		// The price that neither wins nor loses. Longer numbers would not fit next to the others.
		if (h.limit() > 0 && h.limit() < MAX_THREE && !l.containsValue(h.limit()))
		{
			l.put(h.buying ? x.t("Pay at most: ", "Como mucho: ") : x.t("Break even: ", "Sin perder: "), h.limit());
		}
		int i = 0;
		for (Map.Entry<String, Long> e : l.entrySet())
		{
			suggest(box, e.getKey() + x.n(e.getValue()), e.getValue(), i++, l.size());
		}
	}

	private static boolean asksForPrice(Widget question)
	{
		return question.getText().toLowerCase().contains("price");
	}

	/** The price or the quantity suggested for what the game is asking, 0 if there is none. */
	private long suggested()
	{
		Widget question = client.getWidget(InterfaceID.Chatbox.MES_TEXT);
		OfferHelp h = help();
		return h == null || question == null || question.getText() == null || !asksForNumber() ? 0 : asksForPrice(question) ? h.price() : h.quantity();
	}

	/** One of several suggestions that share a line, from left to right. */
	private void suggest(Widget box, String text, long value, int index, int count)
	{
		int width = (box.getWidth() - 20) / count;
		Widget w = box.createChild(-1, WidgetType.TEXT);
		w.setText(text);
		w.setFontId(FontID.VERDANA_11_BOLD);
		w.setTextColor(BROWN);
		w.setXPositionMode(WidgetPositionMode.ABSOLUTE_LEFT);
		w.setOriginalX(10 + index * width);
		w.setYPositionMode(WidgetPositionMode.ABSOLUTE_BOTTOM);
		w.setOriginalY(8);
		w.setWidthMode(WidgetSizeMode.ABSOLUTE);
		w.setOriginalWidth(width);
		w.setOriginalHeight(20);
		w.setXTextAlignment(WidgetTextAlignment.CENTER);
		w.setYTextAlignment(WidgetTextAlignment.CENTER);
		w.setAction(0, texts.t("Set", "Poner"));
		w.setOnOpListener((JavaScriptCallback) ev -> fillIn(value));
		w.setOnMouseRepeatListener((JavaScriptCallback) ev -> w.setTextColor(WHITE));
		w.setOnMouseLeaveListener((JavaScriptCallback) ev -> w.setTextColor(BROWN));
		w.setHasListener(true);
		w.revalidate();
		suggestions.add(w);
	}

	/** Writes the number in the box, as if typed. The player still has to press Enter and then confirm the offer. */
	private void fillIn(long value)
	{
		Widget input = client.getWidget(InterfaceID.Chatbox.MES_TEXT2);
		if (input == null || value <= 0 || !settingUp || !asksForNumber())
		{
			return;
		}
		input.setText(value + "*");
		client.setVarcStrValue(VarClientID.MESLAYERINPUT, String.valueOf(value));
	}

	// ---------- Panel ----------

	private void offersChanged()
	{
		ledger = new Ledger(tracker == null ? new ArrayList<>() : tracker.all());
		everyone = otherCharacters.isEmpty() ? null : Ledger.together(ledger, otherCharacters);
		updatePanel();
	}

	private void updatePanel()
	{
		View v = new View();
		v.ready = tracker != null;
		v.members = client.getWorldType().contains(WorldType.MEMBERS);
		if (tracker != null)
		{
			List<Offer> l = new ArrayList<>();
			for (int i = 0; i < OfferTracker.SLOTS; i++)
			{
				l.add(tracker.slot(i) == null ? null : tracker.slot(i).copy());
			}
			v.slots = l;
		}
		v.ledger = ledger;
		v.everyone = everyone;
		v.missing = missing;
		v.session = session;
		v.coins = coins;
		v.bankSeen = bank >= 0;
		v.help = help();
		v.linked = link.isLinked();
		v.code = link.code();
		v.deviceAdded = link.deviceAdded();
		v.problem = link.problem();
		ZSilenceGePanel p = panel;
		SwingUtilities.invokeLater(() -> p.show(v));
	}

	/** The buttons are pressed on the Swing thread and act on the client thread. */
	private class PanelActions implements ZSilenceGePanel.Actions
	{
		@Override
		public void connect()
		{
			clientThread.invokeLater(() -> link.connect());
		}

		@Override
		public void openCodePage()
		{
			clientThread.invokeLater(() -> link.openCodePage());
		}

		@Override
		public void cancelCode()
		{
			clientThread.invokeLater(() -> link.cancelCode());
		}

		@Override
		public void disconnect()
		{
			clientThread.invokeLater(() -> link.disconnect());
		}

		@Override
		public void setAlert(String uid, boolean on)
		{
			clientThread.invokeLater(() -> link.setAlert(uid, on));
		}

		@Override
		public void setNewOfferAlert(boolean on)
		{
			clientThread.invokeLater(() ->
			{
				setupAlert = on;
				updatePanel();
			});
		}

		@Override
		public void setNewOfferPurpose(int purpose)
		{
			clientThread.invokeLater(() ->
			{
				setupPurpose = purpose;
				updatePanel();
			});
		}

		@Override
		public void setPurpose(List<String> buys, int purpose, Double alchedFor)
		{
			clientThread.invokeLater(() -> link.setPurpose(buys, purpose, alchedFor));
		}

		@Override
		public void setCost(String uid, Double cost)
		{
			clientThread.invokeLater(() -> link.setCost(uid, cost));
		}

		@Override
		public void setExcluded(String uid, boolean on)
		{
			clientThread.invokeLater(() -> link.setExcluded(uid, on));
		}

		@Override
		public void addMissing(List<View.Missing> l)
		{
			clientThread.invokeLater(() ->
			{
				l.stream().filter(missing::contains).forEach(m -> tracker.add(m.entry, m.name));
				missing = new ArrayList<>(missing);
				missing.removeAll(l);
				save();
				offersChanged();
			});
		}

		@Override
		public void restartSession()
		{
			clientThread.invokeLater(() ->
			{
				session = System.currentTimeMillis();
				updatePanel();
			});
		}

		@Override
		public void setCapital(String capital)
		{
			configManager.setConfiguration(ZSilenceGeConfig.GROUP, ZSilenceGeConfig.CAPITAL, capital);
		}

		@Override
		public void setFavorites(String ids)
		{
			configManager.setConfiguration(ZSilenceGeConfig.GROUP, ZSilenceGeConfig.FAVORITES, ids);
		}

		@Override
		public void open(String path)
		{
			LinkBrowser.browse(api.site + path);
		}
	}

	// ---------- Saving ----------

	private class SavedSettings implements SiteLink.Settings
	{
		@Override
		public String key()
		{
			return Objects.toString(config.key(), "");
		}

		@Override
		public String linked()
		{
			return Objects.toString(config.linked(), "");
		}

		@Override
		public void save(String key, String linked)
		{
			configManager.setConfiguration(ZSilenceGeConfig.GROUP, ZSilenceGeConfig.KEY, key);
			configManager.setConfiguration(ZSilenceGeConfig.GROUP, ZSilenceGeConfig.LINKED, linked);
		}
	}

	private void save()
	{
		if (tracker == null)
		{
			return;
		}
		OfferTracker.Saved data = tracker.save();
		String name = tracker.character;
		executor.execute(() ->
		{
			try
			{
				directory.createDirectories();
				// Written apart and then renamed, so a power cut cannot leave half a file.
				Filepath tmp = directory.joinSegment(name + ".tmp");
				tmp.write(gson.toJson(data));
				tmp.moveTo(directory.joinSegment(name + ".json"), StandardCopyOption.REPLACE_EXISTING);
			}
			catch (IOException ex)
			{
				log.warn("The offers could not be saved", ex);
			}
		});
	}

	/** The offers of the other characters that have used the plugin on this computer. Only to add up the profit. */
	private void loadOthers(String character)
	{
		otherCharacters = new ArrayList<>();
		if (!directory.exists())
		{
			return;
		}
		executor.execute(() ->
		{
			List<Offer> l = new ArrayList<>();
			try (Stream<Filepath> files = directory.walk(1))
			{
				files.map(Filepath::getFileName)
					.filter(n -> n.matches("[0-9a-f]{12}\\.json") && !n.startsWith(character))
					.map(n -> load(n.substring(0, n.indexOf('.'))))
					.filter(Objects::nonNull)
					.forEach(s -> l.addAll(new OfferTracker("", s).all()));
			}
			catch (IOException | RuntimeException ex)
			{
				log.warn("The offers of the other characters could not be read", ex);
			}
			clientThread.invokeLater(() ->
			{
				if (tracker != null && tracker.character.equals(character))
				{
					otherCharacters = l;
					offersChanged();
				}
			});
		});
	}

	private OfferTracker.Saved load(String character)
	{
		Filepath file = directory.joinSegment(character + ".json");
		if (!file.exists())
		{
			return null;
		}
		try (BufferedReader r = file.openBufferedReader())
		{
			return gson.fromJson(r, OfferTracker.Saved.class);
		}
		catch (IOException | JsonParseException ex)
		{
			log.warn("The saved offers could not be read", ex);
			return null;
		}
	}
}
