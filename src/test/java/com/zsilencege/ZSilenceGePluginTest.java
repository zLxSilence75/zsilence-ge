package com.zsilencege;

import net.runelite.client.RuneLite;
import net.runelite.client.externalplugins.ExternalPluginManager;

/** Opens RuneLite in developer mode with this plugin loaded (gradlew run). */
public class ZSilenceGePluginTest
{
	@SuppressWarnings("unchecked")
	public static void main(String[] args) throws Exception
	{
		ExternalPluginManager.loadBuiltin(ZSilenceGePlugin.class);
		RuneLite.main(args);
	}
}
