package com.zsilencege;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.Point;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.tooltip.Tooltip;
import net.runelite.client.ui.overlay.tooltip.TooltipManager;

/** Paints the slots of the Grand Exchange window with the colour of what to do with each one, and says it in words when pointed at. */
class SlotOverlay extends Overlay
{
	private static final Color SHADE = new Color(0, 0, 0, 150);

	private final Client client;
	private final ZSilenceGePlugin plugin;
	private final ZSilenceGeConfig config;
	private final TooltipManager tooltips;

	@Inject
	SlotOverlay(Client client, ZSilenceGePlugin plugin, ZSilenceGeConfig config, TooltipManager tooltips)
	{
		super(plugin);
		this.client = client;
		this.plugin = plugin;
		this.config = config;
		this.tooltips = tooltips;
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.MANUAL);
		drawAfterInterface(InterfaceID.GE_OFFERS);
	}

	@Override
	public Dimension render(Graphics2D g)
	{
		if ((!config.colorSlots() && !config.slotTooltip()) || isVisible(InterfaceID.GeOffers.SETUP) || isVisible(InterfaceID.GeOffers.DETAILS))
		{
			return null;
		}
		long now = System.currentTimeMillis();
		Point mouse = client.getMouseCanvasPosition();
		for (int i = 0; i < OfferTracker.SLOTS; i++)
		{
			Offer o = plugin.offerIn(i);
			Widget slot = client.getWidget(InterfaceID.GeOffers.INDEX_0 + i);
			if (o == null || slot == null || slot.isHidden())
			{
				continue;
			}
			Calc.SlotAdvice advice = plugin.advise(o, now);
			if (config.colorSlots())
			{
				paint(g, slot.getBounds(), o, Ui.color(advice.advice), now);
			}
			if (config.slotTooltip() && mouse != null && slot.getBounds().contains(mouse.getX(), mouse.getY()) && !client.isMenuOpen())
			{
				tooltips.add(new Tooltip(plugin.texts().advice(o, advice)));
			}
		}
		return null;
	}

	private boolean isVisible(int widget)
	{
		Widget w = client.getWidget(widget);
		return w != null && !w.isHidden();
	}

	private void paint(Graphics2D g, Rectangle r, Offer o, Color color, long now)
	{
		Object before = g.getRenderingHint(RenderingHints.KEY_ANTIALIASING);
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setColor(new Color(color.getRed(), color.getGreen(), color.getBlue(), 22));
		g.fillRoundRect(r.x + 1, r.y + 1, r.width - 2, r.height - 2, 8, 8);
		g.setColor(color);
		g.setStroke(new BasicStroke(2));
		g.drawRoundRect(r.x + 1, r.y + 1, r.width - 3, r.height - 3, 8, 8);
		// Nobody knows when an offer was placed if it was there before the plugin.
		if (!o.isFinished() && !o.late)
		{
			String time = plugin.texts().duration((now - o.placed) / 1000);
			g.setFont(FontManager.getRunescapeSmallFont());
			FontMetrics m = g.getFontMetrics();
			int width = m.stringWidth(time) + 8;
			int x = r.x + r.width - width - 4;
			g.setColor(SHADE);
			g.fillRoundRect(x, r.y + 5, width, 15, 8, 8);
			g.setColor(color);
			g.drawString(time, x + 4, r.y + 18);
		}
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, before == null ? RenderingHints.VALUE_ANTIALIAS_DEFAULT : before);
	}
}
