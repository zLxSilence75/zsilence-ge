package com.zsilencege;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Point;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.IntConsumer;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import net.runelite.client.ui.PluginPanel;

/**
 * The side panel: slots, flips and profit, a search for any item, and the help while an offer is being set up.
 * Only used from the Swing thread.
 */
class ZSilenceGePanel extends PluginPanel
{
	private static final int MAX_FLIPS = 15;
	private static final int MAX_ALCHS = 15;
	private static final int MAX_PROFIT_ITEMS = 30;
	private static final int MAX_RESULTS = 8;
	private static final int MAX_SALES = 10;
	private static final int MAX_ASKED = 10;
	private static final int MAX_HELD = 4;
	/** The player is looking at this panel. Read from the client thread. */
	private volatile boolean open;
	private static final int F2P_SLOTS = 3;
	/** An hourly figure means nothing until some time has passed. */
	private static final long MIN_SESSION = 300_000L;
	private static final long HOUR = 3600_000L;
	/** After this many seconds without trades, the price shown may no longer be true. */
	private static final int OLD_PRICE = 3600;

	/** What the buttons do. */
	interface Actions
	{
		void connect();

		void openCodePage();

		void cancelCode();

		void disconnect();

		void setAlert(String uid, boolean on);

		void setNewOfferAlert(boolean on);

		/** What the buy being set up is for. */
		void setNewOfferPurpose(int purpose);

		/** What some buys are for and, if they have been alched, what each unit gave without the runes. */
		void setPurpose(List<String> buys, int purpose, Double alchedFor);

		/** What each unit of a sale cost, or null to ask again. */
		void setCost(String uid, Double cost);

		/** Takes a sale out of the profit, or puts it back. */
		void setExcluded(String uid, boolean on);

		void addMissing(List<View.Missing> l);

		void restartSession();

		void setCapital(String capital);

		/** Item ids separated by commas. */
		void setFavorites(String ids);

		/** Opens a page of zsilence.com. */
		void open(String path);
	}

	private enum Tab
	{
		SLOTS, FLIPS, PROFIT
	}

	private enum Period
	{
		SESSION, TODAY, WEEK, MONTH, ALL
	}

	private enum Order
	{
		PROFIT, RECENT, RETURN
	}

	private final Actions actions;
	private final Prices prices;
	/** Puts the picture of an item in a label. */
	private final BiConsumer<Integer, JLabel> icons;

	private final JPanel status = new JPanel(new BorderLayout());
	private final JPanel tabs = new JPanel(new BorderLayout());
	private final JPanel help = Ui.column(0);
	private final JPanel content = Ui.column(7);
	private final JPanel connection = Ui.column(0);
	private final JScrollPane scroll;
	private final JTextField capital;
	private final JTextField cost;
	private final JTextField search;
	private final PriceChart offerChart = new PriceChart();
	private final PriceChart itemChart = new PriceChart();
	private final Set<Integer> favorites = new LinkedHashSet<>();

	private Texts texts;
	private View view = new View();
	private Tab tab = Tab.SLOTS;
	private Period period = Period.TODAY;
	private Prices.Range range = Prices.Range.DAY;
	/** The item being looked at, 0 if none. */
	private int looking;
	/** The item whose sales are listed under Profit, 0 if none. */
	private int unfolded;
	private Order order = Order.PROFIT;
	private boolean everyone;
	private boolean showExcluded;
	private boolean showKept;
	private boolean showAllHeld;
	/** What is having its purpose changed: an offer, or an item and its purpose. */
	private String choosing;
	/** The ideas on screen are for High Alchemy instead of flips. */
	private boolean alching;
	/** The sale whose cost is being typed. Null for the first one that needs it. */
	private String asking;
	/** What was typed as a cost is not an amount. */
	private boolean wrongCost;

	ZSilenceGePanel(Actions actions, Prices prices, BiConsumer<Integer, JLabel> icons, Texts texts, String savedCapital, String savedFavorites)
	{
		super(false);
		this.actions = actions;
		this.prices = prices;
		this.icons = icons;
		this.texts = texts;

		for (String id : savedFavorites.split(","))
		{
			if (id.matches("\\d{1,9}"))
			{
				favorites.add(Integer.parseInt(id));
			}
		}
		search = Ui.field(() -> t("Search any item", "Buscar un objeto (en inglés)"));
		search.getDocument().addDocumentListener(new DocumentListener()
		{
			@Override
			public void insertUpdate(DocumentEvent e)
			{
				searchChanged();
			}

			@Override
			public void removeUpdate(DocumentEvent e)
			{
				searchChanged();
			}

			@Override
			public void changedUpdate(DocumentEvent e)
			{
			}
		});
		search.addActionListener(e -> found().stream().findFirst().ifPresent(o -> look(o.id)));

		capital = Ui.field(() -> "");
		capital.setText(savedCapital);
		capital.addActionListener(e -> saveCapital());
		capital.addFocusListener(new FocusAdapter()
		{
			@Override
			public void focusLost(FocusEvent e)
			{
				if (e.getOppositeComponent() instanceof JButton)
				{
					// Redrawing now would take away the button before it is released, and it does it itself.
					actions.setCapital(capital.getText().trim());
					return;
				}
				saveCapital();
			}
		});

		cost = Ui.field(() -> t("Cost of each one", "Lo que costó cada uno"));
		cost.addActionListener(e -> saveCost());

		status.setOpaque(false);
		tabs.setOpaque(false);
		JPanel top = Ui.column(8);
		top.setOpaque(true);
		top.setBackground(Ui.PAGE);
		top.setBorder(BorderFactory.createEmptyBorder(10, Ui.MARGIN, 0, Ui.MARGIN));
		top.add(status);
		top.add(search);
		top.add(tabs);

		JPanel moving = Ui.column(7);
		moving.add(help);
		moving.add(content);
		moving.add(connection);
		scroll = Ui.scroll(moving);

		setLayout(new BorderLayout());
		setBackground(Ui.PAGE);
		add(top, BorderLayout.NORTH);
		add(scroll, BorderLayout.CENTER);
		rebuild();
	}

	/** The height is whatever RuneLite gives: what does not fit is scrolled. */
	@Override
	public Dimension getPreferredSize()
	{
		return new Dimension(super.getPreferredSize().width, 0);
	}

	void setTexts(Texts texts)
	{
		this.texts = texts;
		rebuild();
	}

	@Override
	public void onActivate()
	{
		open = true;
	}

	@Override
	public void onDeactivate()
	{
		open = false;
	}

	boolean isOpen()
	{
		return open;
	}

	void show(View v)
	{
		boolean opened = v.help != null && (view.help == null || view.help.itemId != v.help.itemId);
		view = v;
		rebuild();
		if (opened)
		{
			toTop();
		}
	}

	/** There are new prices. */
	void refresh()
	{
		rebuild();
	}

	private void saveCapital()
	{
		String v = capital.getText().trim();
		actions.setCapital(v);
		rebuild(true);
	}

	private void toTop()
	{
		scroll.getViewport().setViewPosition(new Point());
	}

	private String t(String english, String spanish)
	{
		return texts.t(english, spanish);
	}

	private void rebuild()
	{
		rebuild(false);
	}

	private void rebuild(boolean evenIfTyping)
	{
		status.removeAll();
		status.add(Ui.label("zSilence GE", Ui.BOLD.deriveFont(19f), Ui.GOLD), BorderLayout.CENTER);
		status.add(connectionLight(), BorderLayout.EAST);

		help.removeAll();
		if (view.help != null)
		{
			help.add(helpCard(view.help));
			// Everything about this item is already there.
			if (looking == view.help.itemId)
			{
				looking = 0;
			}
		}

		tabs.removeAll();
		tabs.add(Ui.choices(
			tabButton(Tab.SLOTS, t("Slots", "Huecos")),
			tabButton(Tab.FLIPS, "Flips"),
			tabButton(Tab.PROFIT, t("Profit", "Ganancias"))));

		// The fields stay in place while someone is typing in them.
		if (evenIfTyping || !(capital.isFocusOwner() || cost.isFocusOwner()))
		{
			content.removeAll();
			if (!view.missing.isEmpty())
			{
				content.add(missingCard());
			}
			if (looking != 0)
			{
				content.add(itemCard(looking));
			}
			else if (!query().isEmpty())
			{
				results();
			}
			else
			{
				tabContent();
			}
		}

		connection.removeAll();
		connection.add(connectionCard());
		revalidate();
		repaint();
	}

	private void tabContent()
	{
		switch (tab)
		{
			case SLOTS:
				slots();
				break;
			case FLIPS:
				flips();
				break;
			default:
				profit();
		}
	}

	private JButton tabButton(Tab which, String text)
	{
		return Ui.choice(text, tab == which && looking == 0 && query().isEmpty(), () ->
		{
			tab = which;
			looking = 0;
			search.setText("");
			rebuild(true);
			toTop();
		});
	}

	private JLabel icon(int itemId)
	{
		JLabel l = Ui.tile();
		icons.accept(itemId, l);
		return l;
	}

	private JPanel itemHeader(int itemId, String name, String detail, Color detailColor)
	{
		JPanel words = Ui.column(1);
		JLabel title = Ui.label(name, Ui.BOLD, Ui.INK);
		title.setToolTipText(name);
		words.add(title);
		words.add(Ui.label(detail, Ui.SMALL, detailColor));
		JPanel middle = new JPanel(new GridBagLayout());
		middle.setOpaque(false);
		GridBagConstraints wide = new GridBagConstraints();
		wide.weightx = 1;
		wide.fill = GridBagConstraints.HORIZONTAL;
		middle.add(words, wide);
		JPanel p = new JPanel(new BorderLayout(9, 0));
		p.setOpaque(false);
		p.add(icon(itemId), BorderLayout.WEST);
		p.add(middle, BorderLayout.CENTER);
		return p;
	}

	private void message(String text)
	{
		JPanel c = Ui.card();
		c.add(Ui.paragraph(text, Ui.SOFT));
		content.add(c);
	}

	// ---------- Any item ----------

	private String query()
	{
		return search.getText().trim().toLowerCase(Locale.ROOT);
	}

	private void searchChanged()
	{
		looking = 0;
		rebuild(true);
	}

	private void look(int itemId)
	{
		looking = itemId;
		prices.refreshItem(itemId, System.currentTimeMillis());
		rebuild(true);
		toTop();
	}

	/** Names that start with what was typed go first, and then the items that trade the most. */
	private List<Item> found()
	{
		String q = query();
		return q.isEmpty() ? Collections.emptyList() : prices.all().stream()
			.filter(o -> o.name != null && o.name.toLowerCase(Locale.ROOT).contains(q))
			.sorted(Comparator.comparing((Item o) -> !o.name.equalsIgnoreCase(q))
				.thenComparing(o -> !o.name.toLowerCase(Locale.ROOT).startsWith(q))
				.thenComparing(o -> -perDay(o)))
			.limit(MAX_RESULTS)
			.collect(Collectors.toList());
	}

	private static long perDay(Item o)
	{
		return o.day == null ? 0 : o.day.highVolume + o.day.lowVolume;
	}

	private void results()
	{
		List<Item> l = found();
		if (l.isEmpty())
		{
			message(!prices.all().isEmpty() ? t("No item has that name.", "Ningún objeto se llama así. Escríbelo en inglés, como en el juego.")
				: view.ready ? t("Loading prices…", "Cargando precios…")
				: t("Log in to load the prices.", "Entra en el juego para cargar los precios."));
			return;
		}
		for (Item o : l)
		{
			long sell = Calc.sellPrice(o);
			JPanel c = Ui.card();
			c.add(itemHeader(o.id, o.name, sell > 0 ? t("Sells for ", "Se vende a ") + texts.gp(sell) : t("No recent prices", "Sin precios recientes"), Ui.SOFT));
			Ui.onClick(c, () -> look(o.id));
			content.add(c);
		}
	}

	private JPanel itemCard(int id)
	{
		JPanel c = Ui.card();
		Item o = prices.get(id);
		c.add(Ui.link(t("Back", "Volver"), () ->
		{
			looking = 0;
			rebuild(true);
		}));
		c.add(itemHeader(id, o == null || o.name == null ? "" : o.name, o != null && o.members ? t("Members item", "Solo para miembros") : t("Free-to-play item", "Para todos"), Ui.SOFT));
		long now = System.currentTimeMillis();
		Calc.Flip f = o == null ? null : Calc.flip(o, 0, 0);
		if (f == null)
		{
			c.add(Ui.paragraph(t("There are no recent prices for this item.", "No hay precios recientes de este objeto."), Ui.SOFT));
		}
		else
		{
			long sellNow = Calc.instantPrice(o, false, f.sell, now / 1000);
			long buyNow = Calc.instantPrice(o, true, f.buy, now / 1000);
			c.add(Ui.row(t("Sell at", "Vende a"), texts.gp(f.sell), Ui.GOLD));
			c.add(Ui.row(t("You get each", "Recibes por unidad"), texts.gp(f.sell - f.tax), Ui.INK));
			if (sellNow > 0)
			{
				c.add(Ui.row(t("To sell right now", "Para vender ya"), texts.gp(sellNow), Ui.INK));
			}
			c.add(Ui.row(t("Buy at", "Compra a"), texts.gp(f.buy), Ui.GOLD));
			if (buyNow > 0)
			{
				c.add(Ui.row(t("To buy right now", "Para comprar ya"), texts.gp(buyNow), Ui.INK));
			}
			c.add(Ui.row(t("Flip profit each", "Ganas al revender"), texts.signed(f.each), color(f.each)));
			c.add(Ui.row(t("On what you spend", "Sobre lo que gastas"), texts.percent((double) f.each / f.buy), color(f.each)));
			if (o.limit > 0 && f.each > 0)
			{
				c.add(Ui.row(t("With the whole limit", "Con todo el límite"), texts.signed(f.each * o.limit), color(f.each)));
			}
		}
		if (f != null && id == Calc.BOND)
		{
			c.add(bondNote());
		}
		long offered = view.slots.stream().filter(x -> x != null && x.itemId == id && !x.isFinished()).mapToLong(x -> x.price).findFirst().orElse(0);
		c.add(charted(itemChart, id, f, offered));
		chance(c, id, f);
		if (o != null && o.alch > 0)
		{
			c.add(Ui.row(t("High Alchemy gives", "High Alchemy da"), texts.gp(o.alch), Ui.INK));
			Calc.Alch a = Calc.alch(o, prices.get(Calc.NATURE_RUNE), 0, 0);
			if (a != null)
			{
				c.add(Ui.row(t("Alch profit each", "Ganas por alch"), texts.signed(a.each), color(a.each)));
			}
		}
		if (o != null && o.day != null)
		{
			c.add(Ui.row(t("Traded per day", "Se mueven al día"), texts.n(perDay(o)), Ui.INK));
		}
		if (o != null)
		{
			limit(c, o, now);
		}
		Ledger.Holding held = view.ledger.holdings.get(id);
		if (held != null)
		{
			c.add(Ui.row(t("You hold ", "Tienes ") + texts.n(held.quantity) + t(", paid", ", a"), texts.gp(Math.round(held.average())), Ui.INK));
		}
		boolean favorite = favorites.contains(id);
		c.add(Ui.buttons(
			Ui.button(favorite ? t("Forget", "Quitar") : t("Favourite", "Favorito"), !favorite, () -> setFavorite(id, !favorite)),
			Ui.button(t("Website", "Ver en la web"), false, () -> actions.open("/objeto/" + id))));
		return c;
	}

	private void setFavorite(int id, boolean on)
	{
		if (on)
		{
			favorites.add(id);
		}
		else
		{
			favorites.remove(id);
		}
		actions.setFavorites(favorites.stream().map(String::valueOf).collect(Collectors.joining(",")));
		rebuild(true);
	}

	/**
	 * The chart of an item with its three periods and what has happened in the one chosen.
	 *
	 * @param flip    the prices to buy and sell at, null if unknown
	 * @param offered the price of the player's own offer, 0 if there is none
	 */
	private JPanel charted(PriceChart chart, int itemId, Calc.Flip flip, long offered)
	{
		List<Prices.Point> points = prices.series(itemId, range, System.currentTimeMillis());
		chart.show(points, range, texts, flip == null ? 0 : flip.buy, flip == null ? 0 : flip.sell, offered);
		JPanel p = Ui.column(4);
		p.add(chart);
		p.add(Ui.choices(
			rangeButton(Prices.Range.DAY, t("Day", "Día")),
			rangeButton(Prices.Range.WEEK, t("Week", "Semana")),
			rangeButton(Prices.Range.MONTH, t("Month", "Mes"))));
		Double change = PriceChart.change(points);
		if (change != null)
		{
			p.add(Ui.row(t("Price change", "Cambio del precio"), texts.percent(change), color(Math.round(change * 1000))));
		}
		PriceChart.Summary s = PriceChart.summary(points);
		if (s != null)
		{
			p.add(Ui.row(t("Lowest and highest", "Mínimo y máximo"), texts.axis(s.lowest) + t(" to ", " a ") + texts.axis(s.highest), Ui.INK));
			p.add(Ui.row(t("Average to buy", "Media al comprar"), texts.gp(Math.round(s.buy)), Ui.INK));
			p.add(Ui.row(t("Average to sell", "Media al vender"), texts.gp(Math.round(s.sell)), Ui.INK));
		}
		return p;
	}

	/** How often this flip would have worked during the last day. */
	private void chance(JPanel c, int itemId, Calc.Flip f)
	{
		Double v = f == null || f.each <= 0 ? null : Calc.chance(prices.day(itemId, System.currentTimeMillis()), f.buy, f.sell);
		if (v != null)
		{
			c.add(Ui.row(t("Would have worked today", "Hoy habría salido"), Math.round(v * 10) + t(" of 10 times", " de cada 10"), v >= 0.6 ? Ui.WIN : v < 0.3 ? Ui.LOSE : Ui.INK));
		}
	}

	private JComponent rangeButton(Prices.Range which, String text)
	{
		return Ui.choice(text, range == which, () ->
		{
			range = which;
			rebuild(true);
		});
	}

	/** How much of the 4-hour buy limit is left. */
	private void limit(JPanel c, Item o, long now)
	{
		if (o.limit <= 0)
		{
			return;
		}
		int used = view.ledger.limitUsed(o.id, now);
		c.add(Ui.row(t("4-hour buy limit", "Límite cada 4 h"), (used > 0 ? texts.n(used) + " / " : "") + texts.n(o.limit), used >= o.limit ? Ui.LOSE : Ui.INK));
		if (used > 0)
		{
			c.add(Ui.row(t("Resets in", "Se renueva en"), texts.countdown(view.ledger.limitResetsIn(o.id, now) / 1000), Ui.INK));
		}
	}

	// ---------- Setting up an offer ----------

	private JPanel helpCard(OfferHelp h)
	{
		JPanel c = Ui.card(Ui.GOLD);
		c.add(itemHeader(h.itemId, h.name, h.buying ? t("You are buying", "Vas a comprar") : t("You are selling", "Vas a vender"), Ui.SOFT));
		if (h.buying)
		{
			c.add(purposes(h.purpose, h.alch != null, actions::setNewOfferPurpose));
		}

		if (h.flip == null)
		{
			c.add(Ui.paragraph(t("There are no recent prices for this item.", "No hay precios recientes de este objeto."), Ui.SOFT));
		}
		else if (h.buying)
		{
			c.add(Ui.row(t("Buy at", "Compra a"), texts.gp(h.flip.buy), Ui.GOLD));
			if (h.instant > 0)
			{
				c.add(Ui.row(t("To buy right now", "Para comprar ya"), texts.gp(h.instant), Ui.INK));
			}
			if (h.quantity() > 0)
			{
				c.add(Ui.row(t("Quantity", "Cantidad"), texts.n(h.quantity()), Ui.GOLD));
			}
			else if (h.purpose != Offer.KEEP && !h.flip.limitReached && !view.bankSeen && Texts.parseAmount(capital.getText()) <= 0)
			{
				c.add(Ui.paragraph(t("To know how many to buy, open your bank once or write your capital in Flips.", "Para saber cuántos comprar, abre el banco una vez o escribe tu capital en Flips."), Ui.GOLD));
			}
			if (h.purpose == Offer.KEEP)
			{
				c.add(keepNote());
			}
			else if (h.toAlch())
			{
				alchRows(c, h);
			}
			else
			{
				c.add(Ui.row(t("Then sell at", "Luego vende a"), texts.gp(h.flip.sell), Ui.INK));
				c.add(Ui.row(t("GE tax", "Impuesto del GE"), texts.gp(h.flip.tax), Ui.INK));
				c.add(Ui.row(t("Profit each", "Ganas por unidad"), texts.signed(h.each()), color(h.each())));
				if (h.quantity() > 0)
				{
					c.add(Ui.row(t("Total profit", "Ganas en total"), texts.signed(h.flip.total()), color(h.flip.total())));
				}
				if (h.alchPays())
				{
					c.add(Ui.row(t("With High Alchemy, each", "Con High Alchemy, cada uno"), texts.signed(h.alch.each), Ui.WIN));
				}
			}
			if (h.flip.limitReached)
			{
				c.add(Ui.paragraph(t("You have used up its 4-hour buy limit.", "Ya has gastado su límite de compra de 4 horas."), Ui.LOSE));
			}
			else if (h.toAlch() && !h.alchPays())
			{
				c.add(Ui.paragraph(t("Alching it loses coins at this price.", "A este precio, alchearlo pierde dinero."), Ui.LOSE));
			}
			else if (h.each() <= 0 && h.purpose == Offer.RESELL)
			{
				c.add(Ui.paragraph(t("Reselling it leaves no profit right now.", "Ahora mismo revenderlo no deja beneficio."), Ui.LOSE));
			}
			if (h.itemId == Calc.BOND)
			{
				c.add(bondNote());
			}
			limit(c, h.flip.item, System.currentTimeMillis());
		}
		else
		{
			c.add(Ui.row(t("Sell at", "Vende a"), texts.gp(h.flip.sell), Ui.GOLD));
			if (h.instant > 0)
			{
				c.add(Ui.row(t("To sell right now", "Para vender ya"), texts.gp(h.instant), Ui.INK));
			}
			c.add(Ui.row(t("GE tax", "Impuesto del GE"), texts.gp(h.flip.tax), Ui.INK));
			c.add(Ui.row(t("You get each", "Recibes por unidad"), texts.gp(h.flip.sell - h.flip.tax), Ui.INK));
			if (h.cost > 0)
			{
				c.add(Ui.row(t("You bought at", "Compraste a"), texts.gp(Math.round(h.cost)), Ui.INK));
				c.add(Ui.row(t("Profit each", "Ganas por unidad"), texts.signed(h.each()), color(h.each())));
				if (h.each() < 0)
				{
					c.add(Ui.row(t("Break even at", "Sin perder, a"), texts.gp(Calc.breakEven(h.cost, h.itemId)), Ui.INK));
				}
			}
		}
		if (h.age > OLD_PRICE)
		{
			c.add(Ui.paragraph(t("The last trade was ", "La última operación fue ") + texts.ago(h.age) + t(": the price may have changed.", ": el precio puede haber cambiado."), Ui.GOLD));
		}
		Long typed = h.typed == h.price() ? null : h.eachTyped();
		if (typed != null)
		{
			c.add(Ui.row(t("Your price: ", "Tu precio: ") + texts.axis(h.typed), texts.signed(typed) + t(" each", " c/u"), color(typed)));
		}
		c.add(charted(offerChart, h.itemId, h.flip, h.typed));
		if (h.buying && h.purpose == Offer.RESELL)
		{
			chance(c, h.itemId, h.flip);
		}

		c.add(Ui.choices(
			Ui.choice(t("Alert on", "Activar alerta"), h.alert, () -> actions.setNewOfferAlert(true)),
			Ui.choice(t("No alert", "No activar"), !h.alert, () -> actions.setNewOfferAlert(false))));
		if (h.alert)
		{
			c.add(Ui.paragraph(view.linked
				? t("Your phone will tell you when it fills or falls behind.", "Te avisará en el móvil cuando avance, se complete o se quede atrás.")
				: t("Connect with zsilence.com below to get it on your phone.", "Conecta abajo con zsilence.com para que te llegue al móvil."), Ui.SOFT));
		}
		return c;
	}

	/** Resell, High Alchemy or keep. */
	private JComponent purposes(int now, boolean canAlch, IntConsumer choose)
	{
		return Ui.choices(IntStream.of(Offer.RESELL, Offer.ALCH, Offer.KEEP).filter(p -> p != Offer.ALCH || canAlch || now == Offer.ALCH)
			.mapToObj(p -> Ui.choice(texts.purpose(p), now == p, () -> choose.accept(p))).toArray(JComponent[]::new));
	}

	private JComponent keepNote()
	{
		return Ui.paragraph(t("It is for you: it counts as neither profit nor loss.", "Es para ti: no cuenta como ganancia ni como pérdida."), Ui.SOFT);
	}

	private boolean canAlch(int itemId)
	{
		Item o = prices.get(itemId);
		return o != null && o.alch > 0 && itemId != Calc.NATURE_RUNE;
	}

	private void alchRows(JPanel c, OfferHelp h)
	{
		c.add(Ui.row(t("High Alchemy gives", "High Alchemy da"), texts.gp(h.alch.item.alch), Ui.INK));
		c.add(Ui.row("Nature rune", texts.gp(h.alch.rune), Ui.INK));
		c.add(Ui.row(t("Alch profit each", "Ganas por alch"), texts.signed(h.alch.each), color(h.alch.each)));
		if (h.quantity() > 0)
		{
			c.add(Ui.row(t("Total profit", "Ganas en total"), texts.signed(h.alch.total()), color(h.alch.total())));
		}
		c.add(Ui.row(t("Never pay more than", "No pagues más de"), texts.gp(h.alch.most()), Ui.GOLD));
		c.add(Ui.row(t("If you resell it, each", "Si lo revendes, cada uno"), texts.signed(h.each()), color(h.each())));
		c.add(alchNote());
	}

	private JComponent bondNote()
	{
		return Ui.paragraph(t("Selling a bond you have bought costs 10% of its value.", "Volver a vender un bond comprado cuesta un 10 % de su valor."), Ui.SOFT);
	}

	private JComponent alchNote()
	{
		return Ui.paragraph(t("High Alchemy needs Magic 55. Counted with a fire staff.", "High Alchemy pide Magic 55. Calculado con un fire staff."), Ui.SOFT);
	}

	private static Color color(long v)
	{
		return v > 0 ? Ui.WIN : v < 0 ? Ui.LOSE : Ui.INK;
	}

	// ---------- Slots ----------

	private void slots()
	{
		if (!view.ready)
		{
			message(t("Log in to see your Grand Exchange offers.", "Entra en el juego para ver tus ofertas del Grand Exchange."));
			return;
		}
		long used = view.slots.stream().filter(Objects::nonNull).count();
		if (used == 0)
		{
			message(t("You have no offers. Look at Flips for ideas.", "No tienes ofertas puestas. Mira en Flips si quieres ideas."));
			return;
		}
		long now = System.currentTimeMillis();
		long total = 0;
		for (Offer o : view.slots)
		{
			Long v = o == null ? null : expected(o, now);
			total += v == null ? 0 : v;
		}
		int slots = view.members ? OfferTracker.SLOTS : F2P_SLOTS;
		content.add(Ui.row(Ui.label(texts.n(used) + t(" of ", " de ") + Math.max(used, slots) + t(" slots", " huecos"), Ui.SMALL, Ui.SOFT),
			total == 0 ? null : Ui.label(t("In total, ", "En total, ") + texts.signed(total), Ui.BOLD.deriveFont(12f), color(total))));
		for (Offer o : view.slots)
		{
			if (o != null)
			{
				content.add(slotCard(o, now));
			}
		}
	}

	/** What an offer will leave with what it is for. Null when it cannot be known, when it is to be kept or when the advice is to give up buying. */
	private Long expected(Offer o, long now)
	{
		Item item = prices.get(o.itemId);
		if (o.isBuy() && o.purpose != Offer.RESELL)
		{
			return o.purpose == Offer.KEEP ? null : Calc.expectedAlch(o, item, prices.get(Calc.NATURE_RUNE));
		}
		Double cost = view.ledger.costOf(o);
		return o.isBuy() && Calc.advise(o, item, prices.get(Calc.NATURE_RUNE), cost, now).advice == Calc.Advice.NO_PROFIT ? null : Calc.expected(o, item, cost);
	}

	/** What a buy that is to be resold would leave with High Alchemy. Null when it cannot be known or it would lose money. */
	private Long orAlch(Offer o)
	{
		Long v = o.purpose != Offer.RESELL ? null : Calc.expectedAlch(o, prices.get(o.itemId), prices.get(Calc.NATURE_RUNE));
		return v == null || v <= 0 ? null : v;
	}

	private JPanel slotCard(Offer o, long now)
	{
		JPanel c = Ui.card();
		JPanel header = itemHeader(o.itemId, o.name, (o.isBuy() ? t("Buying at ", "Compras a ") : t("Selling at ", "Vendes a ")) + texts.gp(o.price), Ui.SOFT);
		Ui.onClick(header, () -> look(o.itemId));
		c.add(header);
		Double cost = view.ledger.costOf(o);
		Calc.SlotAdvice a = Calc.advise(o, prices.get(o.itemId), prices.get(Calc.NATURE_RUNE), cost, now);
		c.add(Ui.progress((double) o.filled / o.total, Ui.color(a.advice)));
		// Nobody knows when an offer was placed if it was there before the plugin.
		String since = o.isFinished() || o.late ? "" : ", " + texts.duration((now - o.placed) / 1000);
		c.add(Ui.row(Ui.label(texts.n(o.filled) + t(" of ", " de ") + texts.n(o.total) + since, Ui.SMALL, Ui.SOFT), Ui.chip(texts.shortAdvice(a.advice), Ui.color(a.advice))));
		if (a.advice != Calc.Advice.WAIT)
		{
			c.add(Ui.paragraph(texts.advice(o, a), Ui.INK));
		}
		Long expected = expected(o, now);
		if (expected != null)
		{
			if (o.isBuy() && expected < 0 && a.advice == Calc.Advice.WAIT)
			{
				c.add(Ui.paragraph(o.purpose == Offer.ALCH ? t("Right now alching it would lose money.", "Ahora mismo, alchearlo perdería dinero.")
					: t("Right now reselling it would lose money.", "Ahora mismo, revenderlo perdería dinero."), Ui.LOSE));
			}
			c.add(Ui.row(o.isBuy() ? o.purpose == Offer.ALCH ? t("With High Alchemy", "Con High Alchemy") : t("If you resell it", "Si lo revendes") : o.isFinished() ? t("You have made", "Has ganado") : t("You will make", "Vas a ganar"), texts.signed(expected), color(expected)));
		}
		Long alch = orAlch(o);
		if (alch != null)
		{
			c.add(Ui.row(t("With High Alchemy", "Con High Alchemy"), texts.signed(alch), Ui.WIN));
		}
		if (o.isBuy() && o.purpose == Offer.KEEP)
		{
			c.add(Ui.row(t("It costs you", "Te cuesta"), texts.gp(o.isFinished() || o.filled == o.total ? o.coins : o.price * o.total), Ui.INK));
		}
		if (o.isBuy())
		{
			c.add(Ui.row(Ui.label(t("What for", "Para qué"), Ui.TEXT, Ui.SOFT), Ui.link(texts.purpose(o.purpose), () -> choose(o.uid))));
			if (o.uid.equals(choosing))
			{
				c.add(purposes(o.purpose, canAlch(o.itemId), p -> setPurpose(Collections.singletonList(o.uid), p, null)));
			}
		}
		if (!o.isFinished())
		{
			c.add(Ui.toggle(t("Alert on my phone", "Alerta en el móvil"), o.alert == 1, on -> actions.setAlert(o.uid, on)));
			if (o.alert == 1 && !view.linked)
			{
				c.add(Ui.paragraph(t("Connect with zsilence.com below to get it.", "Conecta abajo con zsilence.com para recibirla."), Ui.SOFT));
			}
		}
		return c;
	}

	/** Opens or closes the choices of what something is for. */
	private void choose(String what)
	{
		choosing = what.equals(choosing) ? null : what;
		rebuild(true);
	}

	private void setPurpose(List<String> buys, int purpose, Double alchedFor)
	{
		choosing = null;
		actions.setPurpose(buys, purpose, alchedFor);
	}

	// ---------- Traded while RuneLite was closed ----------

	private JPanel missingCard()
	{
		JPanel c = Ui.card(Ui.GOLD);
		c.add(Ui.label(t("Not in your history yet", "Faltan en tu historial"), Ui.BOLD, Ui.INK));
		c.add(Ui.paragraph(t("The game shows these trades and the plugin did not see them. The game does not say when they were, so they are added in order, without the exact time.",
			"El juego muestra estas operaciones y el plugin no las vio. El juego no dice cuándo fueron: se añaden en su orden, sin la hora exacta."), Ui.SOFT));
		for (View.Missing m : view.missing)
		{
			JPanel words = Ui.column(0);
			words.add(Ui.label(m.name, Ui.BOLD.deriveFont(12f), Ui.INK));
			words.add(Ui.label((m.entry.buy ? t("Bought ", "Compraste ") : t("Sold ", "Vendiste ")) + texts.n(m.entry.quantity) + t(" for ", " por ") + texts.gp(m.entry.coins), Ui.SMALL, Ui.SOFT));
			c.add(Ui.row(words, Ui.link(t("Add", "Añadir"), () -> actions.addMissing(Collections.singletonList(m)))));
		}
		if (view.missing.size() > 1)
		{
			List<View.Missing> all = view.missing;
			c.add(Ui.button(t("Add all ", "Añadir las ") + all.size(), true, () -> actions.addMissing(all)));
		}
		return c;
	}

	// ---------- Flips ----------

	private void flips()
	{
		JPanel c = Ui.card();
		c.add(Ui.label(t("Your capital", "Tu capital"), Ui.TEXT, Ui.SOFT));
		c.add(capital);
		long typed = Texts.parseAmount(capital.getText());
		boolean wrong = typed < 0 && !capital.getText().trim().isEmpty();
		c.add(Ui.paragraph(wrong
			? t("Write an amount, like 500k or 2m.", "Escribe una cantidad, como 500k o 2m.")
			: typed > 0
				? texts.gp(typed)
				: view.coins > 0
					? view.bankSeen
						? t("Using your coins, with the bank: ", "Se usan tus coins, con las del banco: ") + texts.gp(view.coins)
						: t("Using what you carry: ", "Se usa lo que llevas encima: ") + texts.gp(view.coins) + t(". Open your bank to count it too.", ". Abre el banco para contarlo también.")
					: t("Write it, like 500k or 2m, or open your bank.", "Escríbelo, como 500k o 2m, o abre el banco."), wrong ? Ui.LOSE : Ui.SOFT));
		content.add(c);

		content.add(Ui.choices(
			Ui.choice("Flips", !alching, () -> setAlching(false)),
			Ui.choice("High Alchemy", alching, () -> setAlching(true))));
		if (!alching && !favorites.isEmpty())
		{
			content.add(Ui.label(t("Your favourites", "Tus favoritos"), Ui.BOLD, Ui.INK));
			for (int id : favorites)
			{
				Item o = prices.get(id);
				if (o != null && o.name != null)
				{
					content.add(favoriteCard(o));
				}
			}
			content.add(Ui.label(t("Best flips now", "Los mejores flips ahora"), Ui.BOLD, Ui.INK));
		}

		long money = typed > 0 ? typed : view.coins;
		if (money <= 0)
		{
			return;
		}
		if (alching)
		{
			alchs(money);
			return;
		}
		List<Calc.Flip> l = prices.all().isEmpty() ? Collections.emptyList()
			: Calc.bestFlips(prices.all(), money, view.members, view.ledger, System.currentTimeMillis(), MAX_FLIPS);
		if (l.isEmpty())
		{
			noIdeas();
			return;
		}
		for (Calc.Flip f : l)
		{
			content.add(flipCard(f));
		}
		JPanel more = Ui.card();
		more.add(Ui.paragraph(t("Estimated for about 4 hours, with recent prices and the tax taken. Nothing is guaranteed.",
			"Calculado para unas 4 horas, con precios recientes y el impuesto quitado. Nada está garantizado."), Ui.SOFT));
		more.add(Ui.link(t("See them all on zsilence.com", "Verlos todos en zsilence.com"), () -> actions.open("/flips")));
		content.add(more);
	}

	private void setAlching(boolean on)
	{
		alching = on;
		rebuild(true);
	}

	private void noIdeas()
	{
		message(!view.ready ? t("Log in to load the prices.", "Entra en el juego para cargar los precios.")
			: prices.all().isEmpty() ? t("Loading prices…", "Cargando precios…")
			: t("Nothing good right now with that capital.", "Ahora no hay nada bueno con ese capital."));
	}

	private void alchs(long money)
	{
		List<Calc.Alch> l = Calc.bestAlchs(prices.all(), prices.get(Calc.NATURE_RUNE), money, view.members, view.ledger, System.currentTimeMillis(), MAX_ALCHS);
		if (l.isEmpty())
		{
			noIdeas();
			return;
		}
		for (Calc.Alch a : l)
		{
			content.add(alchCard(a));
		}
		JPanel more = Ui.card();
		more.add(alchNote());
		more.add(Ui.paragraph(t("Estimated for about 4 hours, with recent prices and the nature rune paid. Nothing is guaranteed.",
			"Calculado para unas 4 horas, con precios recientes y la nature rune pagada. Nada está garantizado."), Ui.SOFT));
		more.add(Ui.link(t("See them all on zsilence.com", "Verlos todos en zsilence.com"), () -> actions.open("/alch")));
		content.add(more);
	}

	private JPanel alchCard(Calc.Alch a)
	{
		JPanel c = Ui.card();
		c.add(itemHeader(a.item.id, a.item.name, t("You make ", "Ganas ") + texts.gp(a.total()), Ui.WIN));
		c.add(Ui.row(t("Buy ", "Compra ") + texts.n(a.quantity) + t(" at", " a"), texts.gp(a.buy), Ui.INK));
		c.add(Ui.row(t("Alch profit each", "Ganas por alch"), texts.signed(a.each), Ui.WIN));
		Ui.onClick(c, () -> look(a.item.id));
		return c;
	}

	private JPanel flipCard(Calc.Flip f)
	{
		JPanel c = Ui.card();
		c.add(itemHeader(f.item.id, f.item.name, t("You make ", "Ganas ") + texts.gp(f.total()), Ui.WIN));
		c.add(Ui.row(t("Buy ", "Compra ") + texts.n(f.quantity) + t(" at", " a"), texts.gp(f.buy), Ui.INK));
		c.add(Ui.row(t("Sell at", "Vende a"), texts.gp(f.sell), Ui.INK));
		Ui.onClick(c, () -> look(f.item.id));
		return c;
	}

	private JPanel favoriteCard(Item o)
	{
		JPanel c = Ui.card();
		Calc.Flip f = Calc.flip(o, 0, 0);
		if (f == null)
		{
			c.add(itemHeader(o.id, o.name, t("No recent prices", "Sin precios recientes"), Ui.SOFT));
		}
		else
		{
			c.add(itemHeader(o.id, o.name, texts.signed(f.each) + t(" each", " por unidad"), color(f.each)));
			c.add(Ui.row(t("Buy at", "Compra a"), texts.gp(f.buy), Ui.INK));
			c.add(Ui.row(t("Sell at", "Vende a"), texts.gp(f.sell), Ui.INK));
		}
		Ui.onClick(c, () -> look(o.id));
		return c;
	}

	// ---------- Profit ----------

	private static class ItemProfit
	{
		int id;
		String name;
		long quantity;
		long profit;
		double spent;
		long last;
		final List<Ledger.Trade> trades = new ArrayList<>();
	}

	private static long startOfDay(int daysAgo)
	{
		return LocalDate.now().minusDays(daysAgo).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
	}

	private long periodStart()
	{
		switch (period)
		{
			case SESSION:
				return view.session;
			case TODAY:
				return startOfDay(0);
			case WEEK:
				return startOfDay(6);
			case MONTH:
				return startOfDay(29);
			default:
				return 0;
		}
	}

	private void profit()
	{
		content.add(Ui.choices(
			periodButton(Period.SESSION, t("Session", "Sesión")),
			periodButton(Period.TODAY, t("Today", "Hoy")),
			periodButton(Period.WEEK, t("7 d", "7 d")),
			periodButton(Period.MONTH, t("30 d", "30 d")),
			periodButton(Period.ALL, t("All", "Todo"))));
		if (view.everyone != null)
		{
			JPanel who = Ui.card();
			who.add(Ui.toggle(t("All my characters", "Todos mis personajes"), everyone, on ->
			{
				everyone = on;
				rebuild(true);
			}));
			content.add(who);
		}

		long from = periodStart();
		Ledger ledger = everyone && view.everyone != null ? view.everyone : view.ledger;
		long total = 0;
		long tax = 0;
		double spent = 0;
		Map<Integer, ItemProfit> byItem = new HashMap<>();
		for (Ledger.Trade x : ledger.trades)
		{
			if (x.time < from)
			{
				continue;
			}
			ItemProfit p = byItem.computeIfAbsent(x.itemId, k -> new ItemProfit());
			p.id = x.itemId;
			p.name = x.name;
			p.quantity += x.quantity;
			p.profit += x.profit();
			p.spent += x.buy * x.quantity;
			p.last = Math.max(p.last, x.time);
			p.trades.add(x);
			spent += x.buy * x.quantity;
			total += x.profit();
			tax += x.tax();
		}
		List<Ledger.Sale> unknown = since(ledger.unknown, from);
		List<Ledger.Sale> excluded = since(ledger.excluded, from);

		JPanel c = Ui.card();
		c.add(Ui.label(t("Your profit", "Tu beneficio"), Ui.TEXT, Ui.SOFT));
		c.add(Ui.label(texts.signed(total), Ui.BIG, color(total)));
		long open = System.currentTimeMillis() - view.session;
		if (period == Period.SESSION && total != 0 && open >= MIN_SESSION)
		{
			c.add(Ui.row(t("Per hour", "Por hora"), texts.signed(Math.round((double) total * HOUR / open)), color(total)));
		}
		if (spent > 0)
		{
			c.add(Ui.row(t("On what you spent", "Sobre lo gastado"), texts.percent(total / spent), color(total)));
		}
		if (tax > 0)
		{
			c.add(Ui.row(t("Tax already taken", "Impuesto ya quitado"), texts.gp(tax), Ui.INK));
		}
		if (!unknown.isEmpty())
		{
			c.add(Ui.row(t("Sold, cost unknown", "Vendido sin coste"), texts.gp(unknown.stream().mapToLong(Ledger.Sale::received).sum()), Ui.GOLD));
		}
		if (period == Period.SESSION)
		{
			c.add(Ui.row(Ui.label(t("Open for ", "Llevas ") + texts.countdown(open / 1000), Ui.SMALL, Ui.SOFT), Ui.link(t("Start again", "Empezar de cero"), actions::restartSession)));
		}
		content.add(c);

		if (!unknown.isEmpty())
		{
			askCosts(unknown);
		}
		held();
		if (byItem.isEmpty() && unknown.isEmpty())
		{
			message(t("Nothing sold in this time. When you sell something, what you made shows here.",
				"No has vendido nada en este tiempo. Cuando vendas algo, aquí saldrá lo que has ganado."));
		}
		if (!byItem.isEmpty())
		{
			content.add(Ui.label(t("What you have sold", "Lo que has vendido"), Ui.BOLD, Ui.INK));
		}
		if (byItem.size() > 1)
		{
			content.add(Ui.label(t("Sort by", "Ordenar por"), Ui.SMALL, Ui.SOFT));
			content.add(Ui.choices(
				orderButton(Order.PROFIT, t("Profit", "Ganancia")),
				orderButton(Order.RECENT, t("Date", "Fecha")),
				orderButton(Order.RETURN, t("% made", "% ganado"))));
		}
		byItem.values().stream().sorted(comparator()).limit(MAX_PROFIT_ITEMS).forEach(p -> content.add(profitCard(p, ledger == view.ledger)));
		keptCard();
		if (!excluded.isEmpty())
		{
			excludedCard(excluded);
		}
		if (view.linked)
		{
			JPanel more = Ui.card();
			more.add(Ui.link(t("Full history on zsilence.com", "Historial completo en zsilence.com"), () -> actions.open("/operaciones")));
			content.add(more);
		}
	}

	/** What has been bought and is still there, to be sold or alched. */
	private void held()
	{
		List<Ledger.Stack> l = view.ledger.stacks.stream().filter(s -> s.purpose != Offer.KEEP).collect(Collectors.toList());
		if (l.isEmpty())
		{
			return;
		}
		Collections.reverse(l);
		content.add(Ui.row(Ui.label(t("Not sold yet", "Sin vender"), Ui.BOLD, Ui.INK),
			Ui.label(texts.gp(Math.round(l.stream().mapToDouble(s -> s.cost).sum())), Ui.BOLD, Ui.INK)));
		int shown = showAllHeld ? l.size() : Math.min(l.size(), MAX_HELD);
		l.subList(0, shown).forEach(s -> content.add(stackCard(s)));
		if (l.size() > MAX_HELD)
		{
			content.add(Ui.link(showAllHeld ? t("Show fewer", "Ver menos") : t("Show all ", "Ver los ") + l.size(), () ->
			{
				showAllHeld = !showAllHeld;
				rebuild(true);
			}));
		}
	}

	private JPanel stackCard(Ledger.Stack s)
	{
		JPanel c = Ui.card();
		String key = s.itemId + ":" + s.purpose;
		JPanel header = itemHeader(s.itemId, s.name, texts.n(s.quantity) + t(" at ", " a ") + texts.gp(Math.round(s.average())), Ui.SOFT);
		Ui.onClick(header, () -> look(s.itemId));
		c.add(header);
		c.add(Ui.row(Ui.label(t("What for", "Para qué"), Ui.TEXT, Ui.SOFT), Ui.link(texts.purpose(s.purpose), () -> choose(key))));
		if (key.equals(choosing))
		{
			c.add(purposes(s.purpose, canAlch(s.itemId), p -> setPurpose(s.buys, p, null)));
			if (s.itemId == Calc.NATURE_RUNE)
			{
				c.add(Ui.paragraph(t("If they are for your alchs, choose \"For me\": each alch already counts its rune.", "Si son para tus alchs, elige «Para mí»: cada alch ya cuenta su runa."), Ui.SOFT));
			}
		}
		Item o = prices.get(s.itemId);
		Calc.Alch a = o == null ? null : Calc.alch(o, prices.get(Calc.NATURE_RUNE), 0, 0);
		if (s.purpose == Offer.ALCH && a != null)
		{
			long gain = Math.round(a.most() * (double) s.quantity - s.cost);
			c.add(Ui.row(t("With High Alchemy", "Con High Alchemy"), texts.signed(gain), color(gain)));
			// While it is still buying, what comes later has not been alched.
			if (view.slots.stream().noneMatch(x -> x != null && !x.isFinished() && s.buys.contains(x.uid)))
			{
				c.add(Ui.button(t("Already alched", "Ya alcheado"), true, () -> setPurpose(s.buys, Offer.ALCH, (double) a.most())));
			}
		}
		else if (s.purpose == Offer.RESELL)
		{
			long sell = o == null ? 0 : Calc.sellPrice(o);
			if (sell > 0)
			{
				long gain = Math.round(Calc.afterTax(sell, s.itemId) * (double) s.quantity - s.cost);
				c.add(Ui.row(t("Selling now at ", "Si vendes a ") + texts.axis(sell), texts.signed(gain), color(gain)));
			}
		}
		return c;
	}

	/** What the player has bought to keep, folded. */
	private void keptCard()
	{
		List<Ledger.Stack> l = view.ledger.stacks.stream().filter(s -> s.purpose == Offer.KEEP).collect(Collectors.toList());
		if (l.isEmpty())
		{
			return;
		}
		JPanel c = Ui.card();
		c.add(Ui.toggle(t("Bought for you: ", "Comprado para ti: ") + l.size(), showKept, on ->
		{
			showKept = on;
			rebuild(true);
		}));
		if (showKept)
		{
			c.add(keepNote());
			for (Ledger.Stack s : l)
			{
				JPanel words = Ui.column(0);
				words.add(Ui.label(s.name, Ui.BOLD.deriveFont(12f), Ui.INK));
				words.add(Ui.label(texts.n(s.quantity) + t(" at ", " a ") + texts.gp(Math.round(s.average())), Ui.SMALL, Ui.SOFT));
				String key = s.itemId + ":" + s.purpose;
				c.add(Ui.row(words, Ui.link(t("Change", "Cambiar"), () -> choose(key))));
				if (key.equals(choosing))
				{
					c.add(purposes(s.purpose, canAlch(s.itemId), p -> setPurpose(s.buys, p, null)));
				}
			}
		}
		content.add(c);
	}

	/** Newest first. */
	private static List<Ledger.Sale> since(List<Ledger.Sale> all, long from)
	{
		List<Ledger.Sale> l = all.stream().filter(s -> s.time >= from).collect(Collectors.toList());
		Collections.reverse(l);
		return l;
	}

	private Comparator<ItemProfit> comparator()
	{
		Comparator<ItemProfit> by = order == Order.RECENT ? Comparator.comparingLong(p -> p.last)
			: order == Order.RETURN ? Comparator.comparingDouble(p -> p.spent == 0 ? Double.MAX_VALUE : p.profit / p.spent)
			: Comparator.comparingLong(p -> p.profit);
		return by.reversed();
	}

	private JPanel profitCard(ItemProfit p, boolean mine)
	{
		JPanel c = Ui.card();
		JPanel header = itemHeader(p.id, p.name, texts.signed(p.profit), color(p.profit));
		c.add(header);
		boolean one = p.quantity == 1;
		String done = p.trades.stream().allMatch(x -> x.alched != null) ? t(" alched", one ? " alcheado" : " alcheados") : t(" sold", one ? " vendido" : " vendidos");
		c.add(Ui.row(Ui.label(texts.n(p.quantity) + done, Ui.SMALL, Ui.SOFT),
			p.spent > 0 ? Ui.label(texts.percent(p.profit / p.spent), Ui.SMALL, color(p.profit)) : null));
		Ui.onClick(c, () ->
		{
			unfolded = unfolded == p.id ? 0 : p.id;
			rebuild(true);
		});
		if (unfolded == p.id)
		{
			sales(c, p, mine);
		}
		return c;
	}

	/** Things sold that were not bought with the plugin on: their profit is only known if the player says what they cost. */
	private void askCosts(List<Ledger.Sale> l)
	{
		JPanel c = Ui.card(Ui.GOLD);
		c.add(Ui.label(t("What did it cost you?", "¿Cuánto te costó?"), Ui.BOLD, Ui.INK));
		c.add(Ui.paragraph(t("You did not buy this with the plugin on. Write what you paid for each one, or say you got it yourself.",
			"Esto no lo compraste con el plugin puesto. Escribe lo que pagaste por cada uno, o di que lo conseguiste tú."), Ui.SOFT));
		String chosen = l.stream().anyMatch(s -> s.uid.equals(asking)) ? asking : l.get(0).uid;
		for (Ledger.Sale s : l.subList(0, Math.min(l.size(), MAX_ASKED)))
		{
			JPanel header = itemHeader(s.itemId, s.name, texts.n(s.quantity) + t(" at ", " a ") + texts.gp(Math.round(s.sell)), Ui.SOFT);
			c.add(header);
			if (!s.uid.equals(chosen))
			{
				Ui.onClick(header, () ->
				{
					asking = s.uid;
					cost.setText("");
					wrongCost = false;
					rebuild(true);
				});
				continue;
			}
			asking = chosen;
			c.add(Ui.row(t("You received", "Has recibido"), texts.gp(s.received()), Ui.INK));
			c.add(cost);
			if (wrongCost)
			{
				c.add(Ui.paragraph(t("Write an amount, like 900 or 1.5k.", "Escribe una cantidad, como 900 o 1,5k."), Ui.LOSE));
			}
			c.add(Ui.buttons(
				Ui.button(t("Save", "Guardar"), true, this::saveCost),
				Ui.button(t("Got it myself", "Lo conseguí yo"), false, () -> answerCost(0))));
			c.add(Ui.link(t("Do not count this sale", "No contar esta venta"), () -> actions.setExcluded(s.uid, true)));
		}
		content.add(c);
	}

	private void saveCost()
	{
		long v = Texts.parseAmount(cost.getText());
		if (v < 0)
		{
			wrongCost = true;
			rebuild(true);
			return;
		}
		answerCost(v);
	}

	private void answerCost(long each)
	{
		String uid = asking;
		asking = null;
		wrongCost = false;
		cost.setText("");
		// Whatever comes next has to redraw this part.
		content.requestFocusInWindow();
		if (uid != null)
		{
			actions.setCost(uid, (double) each);
		}
	}

	private void excludedCard(List<Ledger.Sale> l)
	{
		JPanel c = Ui.card();
		c.add(Ui.toggle(t("Sales left out: ", "Ventas que no cuentan: ") + l.size(), showExcluded, on ->
		{
			showExcluded = on;
			rebuild(true);
		}));
		if (showExcluded)
		{
			for (Ledger.Sale s : l)
			{
				JPanel words = Ui.column(0);
				words.add(Ui.label(s.name, Ui.BOLD.deriveFont(12f), Ui.INK));
				words.add(Ui.label(texts.n(s.quantity) + t(" at ", " a ") + texts.gp(Math.round(s.sell)), Ui.SMALL, Ui.SOFT));
				c.add(Ui.row(words, Ui.link(t("Count", "Contar"), () -> actions.setExcluded(s.uid, false))));
			}
		}
		content.add(c);
	}

	/** The latest sales of an item, newest first. */
	private void sales(JPanel c, ItemProfit p, boolean mine)
	{
		for (int i = p.trades.size() - 1; i >= Math.max(0, p.trades.size() - MAX_SALES); i--)
		{
			Ledger.Trade x = p.trades.get(i);
			c.add(Ui.row(Ui.label(texts.n(x.quantity) + ", " + texts.ago((System.currentTimeMillis() - x.time) / 1000), Ui.TEXT, Ui.INK),
				Ui.label(texts.signed(x.profit()), Ui.BOLD, color(x.profit()))));
			c.add(Ui.row(Ui.label(x.alched != null ? texts.n(Math.round(x.buy)) + t(", alched: ", ", alch: ") + texts.gp(Math.round(x.sell)) : x.typed && x.buy == 0 ? t("Got it, sold at ", "Conseguido, a ") + texts.gp(Math.round(x.sell))
					: texts.n(Math.round(x.buy)) + t(" to ", " a ") + texts.gp(Math.round(x.sell)), Ui.SMALL, Ui.SOFT),
				!mine ? null : x.alched != null ? Ui.link(t("Undo", "Deshacer"), () -> setPurpose(Collections.singletonList(x.alched), Offer.ALCH, null)) : x.typed ? Ui.link(t("Change cost", "Cambiar coste"), () ->
				{
					asking = x.sale;
					actions.setCost(x.sale, null);
				}) : Ui.link(t("Leave out", "No contar"), () -> actions.setExcluded(x.sale, true))));
		}
		c.add(Ui.link(t("See prices and chart", "Ver precios y gráfica"), () -> look(p.id)));
	}

	private JComponent orderButton(Order which, String text)
	{
		return Ui.choice(text, order == which, () ->
		{
			order = which;
			rebuild(true);
		});
	}

	private JComponent periodButton(Period which, String text)
	{
		return Ui.choice(text, period == which, () ->
		{
			period = which;
			rebuild(true);
		});
	}

	// ---------- Connection ----------

	/** Next to the name: whether zsilence.com is getting everything. */
	private JComponent connectionLight()
	{
		if (!view.linked)
		{
			return Ui.label("", Ui.SMALL, Ui.SOFT);
		}
		boolean down = view.problem == SiteLink.Problem.NO_CONNECTION;
		JPanel p = new JPanel(new BorderLayout(5, 0));
		p.setOpaque(false);
		p.add(Ui.light(down ? Ui.GOLD : Ui.WIN), BorderLayout.WEST);
		p.add(Ui.label(down ? t("Waiting", "Esperando") : t("Connected", "Conectado"), Ui.SMALL, Ui.SOFT), BorderLayout.CENTER);
		Ui.onClick(p, () -> actions.open("/operaciones"));
		return p;
	}

	private JPanel connectionCard()
	{
		JPanel c = Ui.card();
		if (view.linked && view.code != null)
		{
			c.add(Ui.label(t("Type this code on the other device", "Escríbelo en el otro dispositivo"), Ui.TEXT, Ui.SOFT));
			c.add(Ui.centered(Ui.label(view.code.substring(0, 4) + " " + view.code.substring(4), Ui.BIG, Ui.GOLD)));
			c.add(Ui.paragraph(t("On your phone or other computer: zsilence.com, My trades, RuneLite plugin. It lasts 10 minutes. Nothing gets disconnected.",
				"En el móvil u otro ordenador: zsilence.com, Mis operaciones, Plugin de RuneLite. Dura 10 minutos. No se desconecta nada."), Ui.SOFT));
			c.add(Ui.paragraph(t("Already synced it with the QR code of the website? Then you do not need this.", "¿Ya lo sincronizaste con el QR de la web? Entonces no hace falta."), Ui.GOLD));
			c.add(Ui.buttons(
				Ui.button(t("Open here", "Abrir aquí"), false, actions::openCodePage),
				Ui.button(t("Cancel", "Cancelar"), false, actions::cancelCode)));
			return c;
		}
		if (view.linked)
		{
			if (view.deviceAdded)
			{
				c.add(Ui.label(t("Device added", "Dispositivo añadido"), Ui.BOLD, Ui.WIN));
			}
			c.add(Ui.paragraph(view.problem == SiteLink.Problem.NO_CONNECTION
				? t("zsilence.com is not answering. Your trades are kept here and sent as soon as it does.", "zsilence.com no responde. Tus operaciones se guardan aquí y se envían en cuanto vuelva.")
				: t("Your trades and alerts are saved on zsilence.com.", "Tus operaciones y alertas se guardan en zsilence.com."), Ui.SOFT));
			c.add(Ui.button(t("Add another device", "Añadir otro dispositivo"), true, actions::connect));
			c.add(Ui.buttons(
				Ui.button(t("Open", "Abrir"), false, () -> actions.open("/operaciones")),
				Ui.button(t("Disconnect", "Desconectar"), false, actions::disconnect)));
			return c;
		}
		if (view.code != null)
		{
			c.add(Ui.label(t("Type this code on the website", "Escribe este código en la página"), Ui.TEXT, Ui.SOFT));
			c.add(Ui.centered(Ui.label(view.code.substring(0, 4) + " " + view.code.substring(4), Ui.BIG, Ui.GOLD)));
			c.add(Ui.paragraph(t("The page opens with the code already in. Just press Connect there. It lasts 10 minutes.",
				"La página se abre con el código puesto. Solo pulsa Conectar allí. Dura 10 minutos."), Ui.SOFT));
			c.add(Ui.buttons(
				Ui.button(t("Open page", "Abrir página"), true, actions::openCodePage),
				Ui.button(t("Cancel", "Cancelar"), false, actions::cancelCode)));
			return c;
		}
		c.add(Ui.label(t("Your trades, everywhere", "Tus operaciones, en todas partes"), Ui.BOLD, Ui.INK));
		c.add(Ui.paragraph(t("Connect to keep your full history on zsilence.com and get alerts on your phone. Your offers are sent there, and like any website it sees your IP address. Never your name, email or password.",
			"Conecta para guardar todo tu historial en zsilence.com y recibir alertas en el móvil. Se envían tus ofertas y, como cualquier web, ve tu dirección IP. Nunca tu nombre, correo ni contraseña."), Ui.SOFT));
		if (view.problem != SiteLink.Problem.NONE)
		{
			c.add(Ui.paragraph(problemText(), Ui.LOSE));
		}
		c.add(Ui.button(t("Connect to zsilence.com", "Conectar con zsilence.com"), true, actions::connect));
		return c;
	}

	private String problemText()
	{
		switch (view.problem)
		{
			case CODE_EXPIRED:
				return t("The code has expired. Press Connect to get another.", "El código ha caducado. Pulsa Conectar para pedir otro.");
			case DISCONNECTED:
				return t("It was disconnected from the website.", "Se ha desconectado desde la página.");
			default:
				return t("zsilence.com is not answering. Try again in a minute.", "zsilence.com no responde. Prueba otra vez en un minuto.");
		}
	}
}
