package dev.dragonfly.client.ui;

import net.minecraft.util.Util;

/**
 * Пружина: догоняет цель, чуть перелетает и успокаивается. Ход у неё точный, а не шажками, поэтому одинаков при любой частоте кадров; сменилась
 * цель на полпути — едет к новой с той же скоростью, без рывка. По часам, а не по тикам: на паузе меню живёт.
 */
public final class Spring {
	private final double quick, soft;
	private double at, pace;
	private long last;

	/**
	 * @param quick как быстро, радиан в секунду: 30 — успевает за пятую долю секунды
	 * @param soft как скоро успокоится: 1 — без перелёта вовсе, 0,6 — качнётся один раз, 0,2 — ещё долго дрожит
	 */
	public Spring(double quick, double soft) {
		this.quick = quick;
		this.soft = soft;
	}

	/** Где она сейчас, если тянет её сюда. В первый раз — сразу там. */
	public float follow(double to) {
		long now = Util.getNanos();
		if (last == 0) {
			at = to;
		}
		double time = last == 0 ? 0 : (now - last) / 1e9, away = at - to;
		last = now;
		if (soft >= 1) {
			double left = Math.exp(-quick * time), push = pace + quick * away;
			at = to + left * (away + push * time);
			pace = left * (pace - quick * push * time);
		} else {
			double beat = quick * Math.sqrt(1 - soft * soft), left = Math.exp(-soft * quick * time);
			double sin = Math.sin(beat * time), cos = Math.cos(beat * time);
			at = to + left * (away * cos + (pace + soft * quick * away) / beat * sin);
			pace = left * (pace * cos - (quick * quick * away + soft * quick * pace) / beat * sin);
		}
		return (float) at;
	}

	/** Толкает: к скорости прибавится столько в секунду. */
	public void kick(double speed) {
		pace += speed;
	}

	/** Ставит сюда, и больше она не едет: её держат рукой. */
	public void put(double where) {
		at = where;
		pace = 0;
		last = Util.getNanos();
	}

	public float at() {
		return (float) at;
	}
}
