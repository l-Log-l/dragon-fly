package dev.dragonfly.client.ui;

import net.minecraft.network.chat.Component;

/** Значки. Каждый — знак того же шрифта, что и блочные буквы, поэтому красится и ставится в строку, как буква. Порядок — как в {@code tools/letters/icons.txt}. */
public enum Icon {
	BACK, LOCK, RESET, CHECK, ON, OFF, DOWN, UP, FIND, GO, COME, FREEZE, LAND, STOP, SHOW, NAME, STOW, WARN;

	public final Component text = Paint.block(String.valueOf((char) (0xE000 + ordinal())));
}
