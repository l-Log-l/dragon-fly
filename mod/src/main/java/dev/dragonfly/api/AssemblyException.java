package dev.dragonfly.api;

import net.minecraft.network.chat.Component;

/** Собрать или разобрать конструкцию нельзя. Блоки при этом остаются там, где были. */
public final class AssemblyException extends Exception {
	private final Component reason;

	/** @param reason что сказать игроку */
	public AssemblyException(Component reason) {
		super(reason.getString(), null, false, false);
		this.reason = reason;
	}

	public Component reason() {
		return reason;
	}
}
