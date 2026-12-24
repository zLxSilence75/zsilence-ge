package com.zsilencege;

import java.util.Locale;
import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.Keybind;

@ConfigGroup(ZSilenceGeConfig.GROUP)
public interface ZSilenceGeConfig extends Config
{
	String GROUP = "zsilencege";
	String KEY = "key";
	String LINKED = "linked";
	String CAPITAL = "capital";
	String FAVORITES = "favorites";

	enum Language
	{
		ENGLISH("English"),
		SPANISH("Español");

		private final String label;

		Language(String label)
		{
			this.label = label;
		}

		@Override
		public String toString()
		{
			return label;
		}
	}

	@ConfigItem(keyName = "language", name = "Language / Idioma", description = "Language of the panel / Idioma del panel", position = 1)
	default Language language()
	{
		return "es".equals(Locale.getDefault().getLanguage()) ? Language.SPANISH : Language.ENGLISH;
	}

	@ConfigItem(keyName = "openOnOffer", name = "Open when setting up an offer", description = "Opens the panel with the suggested price when you set up a Grand Exchange offer", position = 2)
	default boolean openOnOffer()
	{
		return true;
	}

	@ConfigItem(keyName = "suggestInChat", name = "Suggest price and quantity", description = "Shows a clickable line with the suggested price or quantity when the game asks for it", position = 3)
	default boolean suggestInChat()
	{
		return true;
	}

	@ConfigItem(keyName = "alertByDefault", name = "Alert on by default", description = "New offers start with their zsilence.com alert on", position = 4)
	default boolean alertByDefault()
	{
		return false;
	}

	@ConfigItem(keyName = "colorSlots", name = "Colour the slots", description = "In the Grand Exchange window, green is a good price or ready to collect, yellow needs a new price and red would lose money. Also shows how long the offer has been there", position = 5)
	default boolean colorSlots()
	{
		return true;
	}

	@ConfigItem(keyName = "slotTooltip", name = "Explain each slot", description = "Pointing at a slot of the Grand Exchange window says what to do with that offer", position = 6)
	default boolean slotTooltip()
	{
		return true;
	}

	@ConfigItem(keyName = "searchFavorites", name = "Favourites with 1", description = "Typing 1 in the Grand Exchange search lists your favourite items", position = 7)
	default boolean searchFavorites()
	{
		return true;
	}

	@ConfigItem(keyName = "suggestKey", name = "Suggestion key", description = "When the game asks for a price or a quantity, this key writes the suggested one. You still have to press Enter", position = 8)
	default Keybind suggestKey()
	{
		return Keybind.NOT_SET;
	}

	/** Random key made by the plugin when connecting. It only identifies this plugin on zsilence.com. */
	@ConfigItem(keyName = KEY, name = "", description = "", hidden = true, secret = true)
	default String key()
	{
		return "";
	}

	/** When it was connected, or empty if it is not. */
	@ConfigItem(keyName = LINKED, name = "", description = "", hidden = true)
	default String linked()
	{
		return "";
	}

	/** Item ids separated by commas. */
	@ConfigItem(keyName = FAVORITES, name = "", description = "", hidden = true)
	default String favorites()
	{
		return "";
	}

	@ConfigItem(keyName = CAPITAL, name = "", description = "", hidden = true)
	default String capital()
	{
		return "";
	}
}
