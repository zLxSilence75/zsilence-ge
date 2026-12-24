package com.zsilencege;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.ToDoubleFunction;
import javax.swing.JComponent;

/**
 * Two lines: what the item sells for and what it can be bought for, with the prices suggested and the player's own offer across.
 * Pointing at it shows the prices of that moment.
 */
class PriceChart extends JComponent
{
	/** The same colours as the charts on zsilence.com. */
	private static final Color SELL = new Color(0x338ced);
	private static final Color BUY = new Color(0xe76624);
	private static final Color OFFER = Ui.INK;
	private static final BasicStroke DASHED = new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 1f, new float[]{4, 3}, 0);
	private static final Color MARGIN_ZONE = new Color(0x2264d98a, true);
	private static final int HEIGHT = 160;
	private static final int ROW = 15;
	private static final int LABEL = 11;
	private static final int FOOTER = 16;
	private static final int MARGIN = 5;

	private Texts texts;
	/** Null while it is loading. */
	private List<Prices.Point> points;
	private Prices.Range range = Prices.Range.DAY;
	private int hoverX = -1;
	/** Prices to mark across the chart, 0 if there is none. */
	private long buyAt;
	private long sellAt;
	private long offer;

	// Where things are drawn, worked out on each paint.
	private int plotWidth;
	private double min;
	private double max;
	private int top;

	PriceChart()
	{
		setPreferredSize(new Dimension(10, HEIGHT));
		MouseAdapter mouse = new MouseAdapter()
		{
			@Override
			public void mouseMoved(MouseEvent e)
			{
				hoverX = e.getX();
				repaint();
			}

			@Override
			public void mouseExited(MouseEvent e)
			{
				hoverX = -1;
				repaint();
			}
		};
		addMouseListener(mouse);
		addMouseMotionListener(mouse);
	}

	void show(List<Prices.Point> points, Prices.Range range, Texts texts, long buyAt, long sellAt, long offer)
	{
		this.points = points;
		this.range = range;
		this.texts = texts;
		this.buyAt = buyAt;
		this.sellAt = sellAt;
		this.offer = offer;
		repaint();
	}

	/** How much the price has changed from the start to the end, or null if it cannot be known. */
	static Double change(List<Prices.Point> points)
	{
		if (points == null)
		{
			return null;
		}
		double first = 0;
		double last = 0;
		for (Prices.Point p : points)
		{
			if (p.high > 0 && p.low > 0)
			{
				last = (p.high + p.low) / 2;
				first = first == 0 ? last : first;
			}
		}
		return first == 0 ? null : last / first - 1;
	}

	/** What has happened in a period. */
	static class Summary
	{
		double lowest = Double.MAX_VALUE;
		double highest;
		/** What it could be bought and sold for on average. */
		double buy;
		double sell;
	}

	/** Null if there have been no trades of both kinds. */
	static Summary summary(List<Prices.Point> points)
	{
		if (points == null)
		{
			return null;
		}
		Summary s = new Summary();
		s.buy = points.stream().mapToDouble(p -> p.low).filter(v -> v > 0).average().orElse(0);
		s.sell = points.stream().mapToDouble(p -> p.high).filter(v -> v > 0).average().orElse(0);
		for (Prices.Point p : points)
		{
			for (double v : new double[]{p.high, p.low})
			{
				if (v > 0)
				{
					s.lowest = Math.min(s.lowest, v);
					s.highest = Math.max(s.highest, v);
				}
			}
		}
		return s.buy > 0 && s.sell > 0 ? s : null;
	}

	@Override
	protected void paintComponent(Graphics graphics)
	{
		Graphics2D g = (Graphics2D) graphics.create();
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
		g.setFont(Ui.SMALL);
		if (points == null || points.size() < 2)
		{
			String s = points == null ? texts.t("Loading the chart…", "Cargando la gráfica…") : texts.t("Not enough trades for a chart.", "Muy pocas ventas para una gráfica.");
			g.setColor(Ui.SOFT);
			g.drawString(s, (getWidth() - g.getFontMetrics().stringWidth(s)) / 2, HEIGHT / 2);
		}
		else
		{
			paintChart(g);
		}
		g.dispose();
	}

	private void paintChart(Graphics2D g)
	{
		min = Double.MAX_VALUE;
		max = 0;
		for (Prices.Point p : points)
		{
			max = Math.max(max, Math.max(p.high, p.low));
			min = Math.min(min, Math.min(p.high > 0 ? p.high : p.low, p.low > 0 ? p.low : p.high));
		}
		// A price far from everything else would flatten the lines: its number is enough.
		double room = Math.max(max - min, max * 0.02);
		double from = min - room;
		double to = max + room;
		List<Mark> marks = new ArrayList<>();
		mark(marks, sellAt, SELL, from, to);
		mark(marks, buyAt, BUY, from, to);
		mark(marks, offer, OFFER, from, to);
		for (Mark k : marks)
		{
			max = Math.max(max, k.price);
			min = Math.min(min, k.price);
		}
		FontMetrics m = g.getFontMetrics();
		String highest = texts.axis(max);
		String lowest = texts.axis(min);
		int side = Math.max(m.stringWidth(highest), m.stringWidth(lowest));
		for (Mark k : marks)
		{
			side = Math.max(side, m.stringWidth(texts.axis(k.price)));
		}
		plotWidth = getWidth() - side - 6;
		top = buyAt > 0 || sellAt > 0 || offer > 0 ? 2 * ROW + 3 : ROW + 3;
		boolean flat = max == min;
		if (flat)
		{
			max += 1;
			min -= 1;
		}

		if (buyAt > 0 && sellAt > buyAt && marks.size() > 1)
		{
			g.setColor(MARGIN_ZONE);
			g.fill(new Rectangle2D.Double(0, y(Math.min(sellAt, max)), plotWidth, y(Math.max(buyAt, min)) - y(Math.min(sellAt, max))));
		}
		g.setColor(Ui.LINE);
		g.drawLine(0, (int) y(max), plotWidth, (int) y(max));
		g.drawLine(0, (int) y(min), plotWidth, (int) y(min));
		labels(g, marks, flat, highest, lowest);

		Prices.Point hovered = hovered();
		if (hovered != null)
		{
			g.setColor(Ui.SOFT);
			g.drawLine((int) x(hovered), top, (int) x(hovered), HEIGHT - FOOTER);
		}
		line(g, p -> p.low, BUY, hovered);
		line(g, p -> p.high, SELL, hovered);
		for (Mark k : marks)
		{
			g.setColor(k.color);
			g.setStroke(k.color == OFFER ? new BasicStroke(1.4f) : DASHED);
			g.draw(new Line2D.Double(0, y(k.price), plotWidth, y(k.price)));
		}
		g.setStroke(new BasicStroke(1f));

		int after = legend(g, texts.t("Sell", "Vender"), SELL, 0, value(p -> p.high, hovered));
		legend(g, texts.t("Buy", "Comprar"), BUY, Math.max(after + 8, getWidth() / 2), value(p -> p.low, hovered));
		int x = 0;
		x = key(g, texts.t("Buy at", "Compra a"), BUY, visible(buyAt), x);
		x = key(g, texts.t("Sell at", "Vende a"), SELL, visible(sellAt), x);
		key(g, texts.t("Your offer", "Tu oferta"), OFFER, visible(offer), x);

		g.setColor(Ui.SOFT);
		int base = HEIGHT - 3;
		if (hovered != null)
		{
			String when = DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", texts.locale()).withZone(ZoneId.systemDefault()).format(Instant.ofEpochSecond(hovered.time));
			g.drawString(when, Math.max(0, Math.min(plotWidth - m.stringWidth(when), (int) x(hovered) - m.stringWidth(when) / 2)), base);
			return;
		}
		g.drawString(range == Prices.Range.DAY ? texts.t("24 h ago", "hace 24 h")
			: range == Prices.Range.WEEK ? texts.t("7 days ago", "hace 7 días") : texts.t("30 days ago", "hace 30 días"), 0, base);
		String now = texts.t("now", "ahora");
		g.drawString(now, plotWidth - m.stringWidth(now), base);
	}

	private static class Mark
	{
		double price;
		Color color;
		/** Where its number goes, moved if there is another too close. */
		double at;
	}

	private static void mark(List<Mark> l, long price, Color color, double from, double to)
	{
		if (price >= Math.max(1, from) && price <= to)
		{
			Mark k = new Mark();
			k.price = price;
			k.color = color;
			l.add(k);
		}
	}

	/** The numbers on the right: the prices marked, and the ends of the scale where there is room. */
	private void labels(Graphics2D g, List<Mark> marks, boolean flat, String highest, String lowest)
	{
		List<Mark> l = new ArrayList<>(marks);
		l.sort(Comparator.comparingDouble(k -> -k.price));
		double free = y(max);
		for (Mark k : l)
		{
			k.at = Math.max(y(k.price), free);
			free = k.at + LABEL;
		}
		double last = y(min);
		for (int i = l.size() - 1; i >= 0; i--)
		{
			l.get(i).at = Math.min(l.get(i).at, last);
			last = l.get(i).at - LABEL;
		}
		for (Mark k : l)
		{
			g.setColor(k.color);
			g.drawString(texts.axis(k.price), plotWidth + 6, (int) k.at + 4);
		}
		g.setColor(Ui.SOFT);
		if (flat)
		{
			if (l.isEmpty())
			{
				g.drawString(texts.axis((max + min) / 2), plotWidth + 6, (int) y((max + min) / 2) + 4);
			}
			return;
		}
		if (l.isEmpty() || l.get(0).at - y(max) >= LABEL)
		{
			g.drawString(highest, plotWidth + 6, (int) y(max) + 4);
		}
		if (l.isEmpty() || y(min) - l.get(l.size() - 1).at >= LABEL)
		{
			g.drawString(lowest, plotWidth + 6, (int) y(min) + 4);
		}
	}

	private long visible(long price)
	{
		return price >= min && price <= max ? price : 0;
	}

	/** What each line across is. */
	private int key(Graphics2D g, String name, Color color, long price, int x)
	{
		if (price <= 0)
		{
			return x;
		}
		g.setColor(color);
		g.setStroke(color == OFFER ? new BasicStroke(1.4f) : DASHED);
		g.drawLine(x, ROW + 8, x + 11, ROW + 8);
		g.setStroke(new BasicStroke(1f));
		g.setColor(Ui.SOFT);
		g.drawString(name, x + 15, ROW + 12);
		return x + 15 + g.getFontMetrics().stringWidth(name) + 8;
	}

	private double x(Prices.Point p)
	{
		long from = points.get(0).time;
		long to = points.get(points.size() - 1).time;
		return MARGIN + (plotWidth - 2d * MARGIN) * (p.time - from) / Math.max(1, to - from);
	}

	private double y(double price)
	{
		double from = top + 6;
		double to = HEIGHT - FOOTER - 6;
		return to - (to - from) * (price - min) / (max - min);
	}

	private Prices.Point hovered()
	{
		if (hoverX < 0)
		{
			return null;
		}
		Prices.Point best = points.get(0);
		for (Prices.Point p : points)
		{
			if (Math.abs(x(p) - hoverX) < Math.abs(x(best) - hoverX))
			{
				best = p;
			}
		}
		return best;
	}

	private void line(Graphics2D g, ToDoubleFunction<Prices.Point> price, Color color, Prices.Point hovered)
	{
		Path2D path = new Path2D.Double();
		boolean started = false;
		for (Prices.Point p : points)
		{
			double v = price.applyAsDouble(p);
			if (v <= 0)
			{
				continue;
			}
			if (started)
			{
				path.lineTo(x(p), y(v));
			}
			else
			{
				path.moveTo(x(p), y(v));
				started = true;
			}
		}
		g.setColor(color);
		g.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		g.draw(path);
		g.setStroke(new BasicStroke(1f));
		if (hovered != null && price.applyAsDouble(hovered) > 0)
		{
			double cx = x(hovered);
			double cy = y(price.applyAsDouble(hovered));
			g.setColor(Ui.CARD);
			g.fill(new Ellipse2D.Double(cx - 5, cy - 5, 10, 10));
			g.setColor(color);
			g.fill(new Ellipse2D.Double(cx - 3.5, cy - 3.5, 7, 7));
		}
	}

	/** The price at the moment pointed at, or else the latest. */
	private double value(ToDoubleFunction<Prices.Point> price, Prices.Point hovered)
	{
		if (hovered != null)
		{
			return price.applyAsDouble(hovered);
		}
		for (int i = points.size() - 1; i >= 0; i--)
		{
			if (price.applyAsDouble(points.get(i)) > 0)
			{
				return price.applyAsDouble(points.get(i));
			}
		}
		return 0;
	}

	private int legend(Graphics2D g, String name, Color color, int x, double value)
	{
		g.setColor(color);
		g.fillRoundRect(x, 4, 8, 8, 3, 3);
		g.setColor(Ui.SOFT);
		g.drawString(name, x + 12, 12);
		int next = x + 12 + g.getFontMetrics().stringWidth(name + " ");
		String v = value > 0 ? texts.axis(value) : "-";
		g.setColor(Ui.INK);
		g.drawString(v, next, 12);
		return next + g.getFontMetrics().stringWidth(v);
	}
}
