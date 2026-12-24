package com.zsilencege;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ScrollPaneConstants;
import javax.swing.Scrollable;
import javax.swing.SwingConstants;
import net.runelite.client.ui.DynamicGridLayout;
import net.runelite.client.ui.FontManager;

/** The few pieces the panel is made of, with the colours and typefaces of zsilence.com. */
final class Ui
{
	static final Color PAGE = new Color(0x2a334b);
	static final Color CARD = new Color(0x1f273b);
	static final Color SUNKEN = new Color(0x182033);
	static final Color LINE = new Color(0x3d4866);
	static final Color INK = new Color(0xe9edf6);
	static final Color SOFT = new Color(0xaab4cc);
	static final Color GOLD = new Color(0xf3c33c);
	static final Color ON_GOLD = new Color(0x1d2233);
	static final Color WIN = new Color(0x62d992);
	static final Color LOSE = new Color(0xff9288);

	/** Words. */
	static final Font TEXT = font(FontManager.getDefaultFont(), Font.PLAIN, 12, "Segoe UI", "Helvetica Neue");
	static final Font SMALL = TEXT.deriveFont(11f);
	/** Names, figures and buttons. */
	static final Font BOLD = font(FontManager.getDefaultBoldFont(), Font.BOLD, 13, "Bahnschrift", "DIN Alternate");
	static final Font BIG = BOLD.deriveFont(22f);

	/** Space around the cards, and also the width of the scroll bar, so both sides look the same. */
	static final int MARGIN = 8;
	private static final int PADDING = 10;
	private static final int ARC = 10;
	private static final int TEXT_WIDTH = 242 - 2 * MARGIN - 2 * PADDING;

	private Ui()
	{
	}

	/** The first of these typefaces that is installed, or the one RuneLite uses. */
	private static Font font(Font other, int style, int size, String... names)
	{
		for (String name : names)
		{
			Font f = new Font(name, style, size);
			if (name.equals(f.getFamily()))
			{
				return f;
			}
		}
		return other.deriveFont((float) size);
	}

	private static Graphics2D smooth(Graphics g)
	{
		Graphics2D s = (Graphics2D) g.create();
		s.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		return s;
	}

	private static void round(Graphics g, Color color, int width, int height, int arc)
	{
		Graphics2D s = smooth(g);
		s.setColor(color);
		s.fillRoundRect(0, 0, width, height, arc, arc);
		s.dispose();
	}

	static JPanel column(int gap)
	{
		JPanel p = new JPanel(new DynamicGridLayout(0, 1, 0, gap));
		p.setOpaque(false);
		return p;
	}

	static JPanel card()
	{
		return card(null);
	}

	/** @param line colour of the outline, null for none */
	static JPanel card(Color line)
	{
		JPanel p = new JPanel(new DynamicGridLayout(0, 1, 0, 5))
		{
			@Override
			protected void paintComponent(Graphics g)
			{
				round(g, CARD, getWidth(), getHeight(), ARC);
				if (line != null)
				{
					Graphics2D s = smooth(g);
					s.setColor(line);
					s.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, ARC, ARC);
					s.dispose();
				}
			}
		};
		p.setOpaque(false);
		p.setBorder(BorderFactory.createEmptyBorder(PADDING, PADDING, PADDING, PADDING));
		return p;
	}

	/** The part of the panel that moves. It is always as wide as the panel. */
	static JScrollPane scroll(JComponent inside)
	{
		class View extends JPanel implements Scrollable
		{
			View()
			{
				super(new BorderLayout());
				setOpaque(true);
				setBackground(PAGE);
				setBorder(BorderFactory.createEmptyBorder(MARGIN, MARGIN, MARGIN, 0));
				add(inside, BorderLayout.NORTH);
			}

			@Override
			public Dimension getPreferredScrollableViewportSize()
			{
				return new Dimension(0, 0);
			}

			@Override
			public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction)
			{
				return 24;
			}

			@Override
			public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction)
			{
				return visible.height;
			}

			@Override
			public boolean getScrollableTracksViewportWidth()
			{
				return true;
			}

			@Override
			public boolean getScrollableTracksViewportHeight()
			{
				return getParent().getHeight() > getPreferredSize().height;
			}
		}

		JScrollPane s = new JScrollPane(new View(), ScrollPaneConstants.VERTICAL_SCROLLBAR_ALWAYS, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
		s.setBorder(BorderFactory.createEmptyBorder());
		s.setBackground(PAGE);
		s.getViewport().setBackground(PAGE);
		s.getVerticalScrollBar().setBackground(PAGE);
		s.getVerticalScrollBar().setPreferredSize(new Dimension(MARGIN, 0));
		s.getVerticalScrollBar().putClientProperty("FlatLaf.style", "track: #2a334b; hoverTrackColor: #2a334b; thumb: #3d4866; hoverThumbColor: #55628a; pressedThumbColor: #55628a; "
			+ "thumbArc: 999; thumbInsets: 0,2,0,1; showButtons: false");
		return s;
	}

	static JLabel label(String text, Font font, Color color)
	{
		JLabel l = plain(new JLabel(text));
		l.setFont(font);
		l.setForeground(color);
		return l;
	}

	/** Names come from outside: they are shown as they are, never as HTML. */
	private static <T extends JComponent> T plain(T c)
	{
		c.putClientProperty("html.disable", Boolean.TRUE);
		return c;
	}

	/** Text that may need several lines. */
	static JTextArea paragraph(String text, Color color)
	{
		JTextArea a = new JTextArea(text);
		a.setFont(SMALL);
		a.setForeground(color);
		a.setLineWrap(true);
		a.setWrapStyleWord(true);
		a.setEditable(false);
		a.setFocusable(false);
		a.setOpaque(false);
		a.setBorder(null);
		// The height depends on the width, which has to be known beforehand.
		a.setSize(TEXT_WIDTH, Short.MAX_VALUE);
		a.setPreferredSize(new Dimension(TEXT_WIDTH, a.getPreferredSize().height));
		return a;
	}

	static JPanel row(JComponent left, JComponent right)
	{
		JPanel p = new JPanel(new BorderLayout(6, 0));
		p.setOpaque(false);
		p.add(left, BorderLayout.CENTER);
		if (right != null)
		{
			p.add(right, BorderLayout.EAST);
		}
		return p;
	}

	static JPanel row(String left, String right, Color color)
	{
		JLabel figure = label(right, BOLD, color);
		// This typeface sits higher than the one for words.
		figure.setBorder(BorderFactory.createEmptyBorder(3, 0, 0, 0));
		return row(label(left, TEXT, SOFT), figure);
	}

	/** Buttons side by side, all the same width. */
	static JPanel buttons(JComponent... l)
	{
		JPanel p = new JPanel(new GridLayout(1, 0, 5, 0));
		p.setOpaque(false);
		for (JComponent c : l)
		{
			p.add(c);
		}
		return p;
	}

	private static JButton flat(String text, Font font, Color ink, Color fill, Color hover, int padding)
	{
		JButton b = new JButton(text)
		{
			@Override
			protected void paintComponent(Graphics g)
			{
				Color c = getModel().isRollover() || isFocusOwner() ? hover : fill;
				if (c != null)
				{
					round(g, c, getWidth(), getHeight(), 8);
				}
				// Drawn here so that no theme adds its own background.
				Graphics2D s = smooth(g);
				Object hints = getToolkit().getDesktopProperty("awt.font.desktophints");
				if (hints instanceof java.util.Map)
				{
					s.addRenderingHints((java.util.Map<?, ?>) hints);
				}
				s.setFont(getFont());
				s.setColor(getForeground());
				int width = s.getFontMetrics().stringWidth(getText());
				int capitals = Math.round(getFont().getSize2D() * 0.7f);
				s.drawString(getText(), Math.max(0, (getWidth() - width) / 2), (getHeight() + capitals) / 2);
				s.dispose();
			}
		};
		plain(b).setFont(font);
		b.setForeground(ink);
		b.setBorder(BorderFactory.createEmptyBorder(padding, 2, padding, 2));
		b.setMargin(new Insets(0, 0, 0, 0));
		b.setOpaque(false);
		b.setContentAreaFilled(false);
		b.setFocusPainted(false);
		b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		return b;
	}

	static JButton button(String text, boolean main, Runnable action)
	{
		JButton b = flat(text, BOLD.deriveFont(12f), main ? ON_GOLD : INK, main ? GOLD : new Color(0x323d59), main ? new Color(0xffd45e) : LINE, 5);
		b.addActionListener(e -> action.run());
		return b;
	}

	/** One of several choices in a {@link #choices} strip. */
	static JButton choice(String text, boolean chosen, Runnable action)
	{
		JButton b = flat(text, BOLD.deriveFont(12f), chosen ? ON_GOLD : SOFT, chosen ? GOLD : null, chosen ? GOLD : LINE, 4);
		b.addActionListener(e -> action.run());
		return b;
	}

	static JPanel choices(JComponent... l)
	{
		JPanel p = new JPanel(new GridLayout(1, 0, 2, 0))
		{
			@Override
			protected void paintComponent(Graphics g)
			{
				round(g, SUNKEN, getWidth(), getHeight(), ARC);
			}
		};
		p.setOpaque(false);
		p.setBorder(BorderFactory.createEmptyBorder(3, 3, 3, 3));
		for (JComponent c : l)
		{
			p.add(c);
		}
		return p;
	}

	/** A few words on their own colour. */
	static JLabel chip(String text, Color color)
	{
		JLabel l = new JLabel(text)
		{
			@Override
			protected void paintComponent(Graphics g)
			{
				round(g, new Color(color.getRed(), color.getGreen(), color.getBlue(), 38), getWidth(), getHeight(), getHeight());
				super.paintComponent(g);
			}
		};
		plain(l).setFont(BOLD.deriveFont(11f));
		l.setForeground(color);
		l.setBorder(BorderFactory.createEmptyBorder(3, 8, 1, 8));
		return l;
	}

	/** Something that is on or off, with its name. All of it can be clicked. */
	static JPanel toggle(String text, boolean on, Consumer<Boolean> action)
	{
		JComponent knob = new JComponent()
		{
			@Override
			protected void paintComponent(Graphics g)
			{
				Graphics2D s = smooth(g);
				int y = (getHeight() - 16) / 2;
				s.setColor(on ? GOLD : LINE);
				s.fillRoundRect(0, y, 30, 16, 16, 16);
				s.setColor(on ? ON_GOLD : SOFT);
				s.fillOval(on ? 16 : 2, y + 2, 12, 12);
				s.dispose();
			}
		};
		knob.setPreferredSize(new Dimension(30, 18));
		JPanel p = row(label(text, TEXT, INK), knob);
		onClick(p, () -> action.accept(!on));
		return p;
	}

	/** A text box that says what it is for while it is empty. */
	static JTextField field(Supplier<String> hint)
	{
		JTextField f = new JTextField()
		{
			@Override
			protected void paintComponent(Graphics g)
			{
				round(g, isFocusOwner() ? GOLD : LINE, getWidth(), getHeight(), 8);
				Graphics2D s = smooth(g);
				s.setColor(SUNKEN);
				s.fillRoundRect(1, 1, getWidth() - 2, getHeight() - 2, 7, 7);
				s.dispose();
				super.paintComponent(g);
				if (getText().isEmpty())
				{
					Graphics2D h = smooth(g);
					h.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
					h.setFont(getFont());
					h.setColor(SOFT);
					h.drawString(hint.get(), getInsets().left, getBaseline(getWidth(), getHeight()));
					h.dispose();
				}
			}
		};
		f.setFont(TEXT);
		f.setForeground(INK);
		f.setCaretColor(INK);
		f.setOpaque(false);
		f.setBackground(new Color(0, true));
		f.setBorder(BorderFactory.createEmptyBorder(6, 9, 6, 9));
		return f;
	}

	static JLabel link(String text, Runnable action)
	{
		JLabel l = label(text, SMALL, GOLD);
		onClick(l, action);
		return l;
	}

	/** Also on everything inside, because a label with a tooltip keeps the clicks for itself. */
	static void onClick(JComponent c, Runnable action)
	{
		for (Component inside : c.getComponents())
		{
			if (inside instanceof JComponent)
			{
				onClick((JComponent) inside, action);
			}
		}
		c.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		c.addMouseListener(new MouseAdapter()
		{
			@Override
			public void mousePressed(MouseEvent e)
			{
				if (e.getButton() == MouseEvent.BUTTON1)
				{
					// Whoever was typing has finished, so the panel can be redrawn.
					e.getComponent().requestFocusInWindow();
					action.run();
				}
			}
		});
	}

	/** What each advice looks like, in the panel and over the slots. */
	static Color color(Calc.Advice a)
	{
		switch (a)
		{
			case COLLECT:
			case WAIT:
				return WIN;
			case MOVE:
				return GOLD;
			case NO_PROFIT:
				return LOSE;
			default:
				return SOFT;
		}
	}

	static JLabel centered(JLabel l)
	{
		l.setHorizontalAlignment(SwingConstants.CENTER);
		return l;
	}

	/** Where the picture of an item goes. */
	static JLabel tile()
	{
		JLabel l = new JLabel()
		{
			@Override
			protected void paintComponent(Graphics g)
			{
				round(g, SUNKEN, getWidth(), getHeight(), 8);
				super.paintComponent(g);
			}
		};
		l.setHorizontalAlignment(SwingConstants.CENTER);
		l.setPreferredSize(new Dimension(40, 38));
		return l;
	}

	/** A small round light. */
	static JComponent light(Color color)
	{
		JComponent c = new JComponent()
		{
			@Override
			protected void paintComponent(Graphics g)
			{
				Graphics2D s = smooth(g);
				s.setColor(color);
				s.fillOval(0, (getHeight() - 8) / 2, 8, 8);
				s.dispose();
			}
		};
		c.setPreferredSize(new Dimension(8, 8));
		return c;
	}

	/** How much of the offer is done, from 0 to 1. */
	static JComponent progress(double part, Color color)
	{
		JComponent c = new JComponent()
		{
			@Override
			protected void paintComponent(Graphics g)
			{
				round(g, SUNKEN, getWidth(), getHeight(), getHeight());
				int width = (int) Math.round(getWidth() * part);
				if (width > 0)
				{
					round(g, color, Math.max(getHeight(), width), getHeight(), getHeight());
				}
			}
		};
		c.setPreferredSize(new Dimension(10, 7));
		return c;
	}
}
