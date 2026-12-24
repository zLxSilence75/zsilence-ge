package com.zsilencege;

import java.text.NumberFormat;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Words and numbers in the chosen language. */
class Texts
{
	private static final Pattern AMOUNT = Pattern.compile("(\\d+(?:[.,]\\d+)*)\\s*([kmb]?)", Pattern.CASE_INSENSITIVE);
	private static final long MAX_AMOUNT = 1_000_000_000_000L;

	private final boolean spanish;
	private final NumberFormat numbers;

	Texts(boolean spanish)
	{
		this.spanish = spanish;
		numbers = NumberFormat.getIntegerInstance(locale());
	}

	String t(String english, String spanishText)
	{
		return spanish ? spanishText : english;
	}

	String n(long v)
	{
		return numbers.format(v);
	}

	String gp(long v)
	{
		return n(v) + " gp";
	}

	/** A profit or a loss. */
	String signed(long v)
	{
		return (v > 0 ? "+" : "") + gp(v);
	}

	String ago(long seconds)
	{
		if (seconds < 60)
		{
			return t("just now", "ahora mismo");
		}
		String v = duration(seconds);
		return t(v + " ago", "hace " + v);
	}

	/** Only the biggest unit, as in "5 min", "2 h" or "3 d". */
	String duration(long seconds)
	{
		return seconds < 3600 ? Math.max(1, seconds / 60) + " min" : seconds < 86400 ? seconds / 3600 + " h" : seconds / 86400 + " d";
	}

	/** What to do with the offer of a slot. */
	String advice(Offer o, Calc.SlotAdvice a)
	{
		switch (a.advice)
		{
			case COLLECT:
				return collect(o);
			case MOVE:
				return o.isBuy()
					? t("Your price is low. Raise it from ", "Tu precio es bajo. Sube de ") + n(o.price) + t(" to ", " a ") + n(a.newPrice) + "."
					: t("Your price is high. Lower it from ", "Tu precio es alto. Baja de ") + n(o.price) + t(" to ", " a ") + n(a.newPrice) + ".";
			case NO_PROFIT:
				return o.isBuy()
					? t("The price has gone up and raising yours leaves no profit. Better cancel it.", "El precio ha subido y subir el tuyo ya no deja beneficio. Mejor cancélala.")
					: t("The price has gone down. Selling at ", "El precio ha bajado. Vender a ") + n(a.newPrice) + t(" would lose money.", " sería perder dinero.");
			case WAIT:
				return t("Good price. Just wait.", "Buen precio. Solo espera.");
			default:
				return t("No recent price to compare with.", "Sin precio reciente para comparar.");
		}
	}

	/** What something is bought for. */
	String purpose(int p)
	{
		return p == Offer.ALCH ? "High Alch" : p == Offer.KEEP ? t("For me", "Para mí") : t("Resell", "Revender");
	}

	/** The same in one or two words. */
	String shortAdvice(Calc.Advice a)
	{
		switch (a)
		{
			case COLLECT:
				return t("Collect", "Recoger");
			case MOVE:
				return t("Change price", "Cambiar precio");
			case NO_PROFIT:
				return t("No profit", "Sin beneficio");
			case WAIT:
				return t("Wait", "Esperar");
			default:
				return t("No data", "Sin datos");
		}
	}

	private String collect(Offer o)
	{
		String state = o.filled == o.total ? t("Done. ", "Lista. ") : t("Cancelled. ", "Cancelada. ");
		if (o.isBuy())
		{
			return state + (o.filled == 0 ? t("Collect your coins.", "Recoge tus coins.")
				: t("Collect ", "Recoge ") + n(o.filled) + t(o.filled == 1 ? " item." : " items.", o.filled == 1 ? " objeto." : " objetos."));
		}
		long coins = o.coins - Calc.tax((long) o.average(), o.itemId) * o.filled;
		return state + (o.filled == 0 ? t("Collect your items.", "Recoge tus objetos.") : t("Collect ", "Recoge ") + gp(coins) + ".");
	}

	/** Hours and minutes, as in "2 h 10 min". */
	String countdown(long seconds)
	{
		long minutes = Math.max(1, (seconds + 59) / 60);
		return minutes < 60 ? minutes + " min" : minutes / 60 + " h" + (minutes % 60 == 0 ? "" : " " + minutes % 60 + " min");
	}

	/** A change, as in "+1.2%". */
	String percent(double part)
	{
		double v = Math.round(part * 1000) / 10d;
		return (v > 0 ? "+" : "") + decimal(v, 1) + t("%", " %");
	}

	/** Prices for the side of a chart: short, but without making two different ones look the same. */
	String axis(double v)
	{
		return v < 10_000_000 ? n(Math.round(v)) : decimal(v / 1e6, 2) + "m";
	}

	private String decimal(double v, int digits)
	{
		NumberFormat f = NumberFormat.getNumberInstance(locale());
		f.setMaximumFractionDigits(digits);
		return f.format(v);
	}

	Locale locale()
	{
		return spanish ? new Locale("es", "ES") : Locale.UK;
	}

	/** Reads "500k", "1.5m", "2,000,000" or "2.000.000". Returns -1 if it is not an amount. */
	static long parseAmount(String s)
	{
		Matcher m = AMOUNT.matcher(s.trim());
		if (!m.matches())
		{
			return -1;
		}
		String digits = m.group(1);
		String unit = m.group(2).toLowerCase(Locale.ROOT);
		double factor = unit.isEmpty() ? 1 : unit.equals("k") ? 1e3 : unit.equals("m") ? 1e6 : 1e9;
		// With a unit, one separator followed by something is a decimal point. Without it, separators group thousands.
		boolean decimal = !unit.isEmpty() && digits.matches("\\d+[.,]\\d+");
		double v = Double.parseDouble(decimal ? digits.replace(',', '.') : digits.replaceAll("[.,]", "")) * factor;
		return v > MAX_AMOUNT ? -1 : Math.round(v);
	}
}
