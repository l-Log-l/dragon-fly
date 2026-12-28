package dev.dragonfly.client.ui;

import java.util.function.DoubleSupplier;
import java.util.function.IntConsumer;
import java.util.function.Supplier;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/**
 * Ползунок: груз на верёвке между двух колышков. Провисает верёвка, как настоящая, — больше всего, когда груз посередине. Узелок на ней —
 * обычное значение, и груз к нему чуть липнет.
 *
 * <p>Пока тянут, груз точно под мышью, а настройка узнаёт о каждом делении; отпустили — узнаёт и об этом: общее для всех уходит на сервер
 * только тогда.
 */
public class Rope extends Control {
	public static final int HEIGHT = 20;
	private static final int BLOCK = 12, SAG = 5, POST = 3, EDGE = POST + BLOCK / 2;
	private static final int LIGHT = 0xFFE9CF9B, DARK = 0xFFB08D57, FAR_LIGHT = 0xFF4F7264, FAR_DARK = 0xFF36554A;

	private final int last;
	private final double usual;
	private final DoubleSupplier at;
	private final IntConsumer drag;
	private final Runnable let;
	private final Supplier<Component> said;
	private boolean dragging;
	/** Мышь, пока тянут. */
	private double mouse;
	/** Доля пути, на которой груз; сколько он ещё не доехал до мыши; как глубоко провис; как дрожит сама верёвка. */
	private final Spring place = new Spring(24, 0.65), reach = new Spring(45, 1), sag = new Spring(26, 0.25), hum = new Spring(85, 0.05);

	/**
	 * @param last номер последнего деления, первое — нулевое
	 * @param usual на каком делении обычное
	 * @param at где груз сейчас; вписанное от руки бывает и между делений
	 * @param said что выбрано, словами: для рассказчика
	 */
	public Rope(Component name, int last, double usual, DoubleSupplier at, IntConsumer drag, Runnable let, Supplier<Component> said) {
		super(100, HEIGHT, name);
		this.last = Math.max(last, 1);
		this.usual = usual;
		this.at = at;
		this.drag = drag;
		this.let = let;
		this.said = said;
		sag.put(1);
	}

	private int room() {
		return getWidth() - 2 * EDGE;
	}

	@Override
	protected void paint(GuiGraphics graphics, int mouseX, int mouseY, boolean off) {
		double now = at.getAsDouble();
		float left = getX() + EDGE, base = getY() + SAG, right = getRight();
		float middle = dragging ? (float) Math.clamp(mouse + reach.follow(0), left, left + room()) : left + place.follow(now / last) * room();
		float part = (middle - getX()) / getWidth(), deep = SAG * 4 * part * (1 - part) * sag.follow(dragging ? 0.75 : 1), wave = hum.follow(0);
		boolean own = Math.abs(now - usual) > 1e-3;

		Shape all = new Shape(graphics);
		int twist = 0;
		for (float x = getX() + 1; x < right - 1; x += 2, twist ^= 1) {
			boolean near = x < middle;
			float along = Math.min(near ? (x + 1 - getX()) / (middle - getX()) : (right - x - 1) / (right - middle), 1);
			float y = base + Paint.snap(deep * along + wave * Math.sin(Math.PI * along) * (twist == 0 ? 1 : 0.9));
			int over = off || !near ? FAR_LIGHT : LIGHT, under = off || !near ? FAR_DARK : DARK;
			all.rect(x, y, x + 2, y + 1, twist == 0 ? under : over).rect(x, y + 1, x + 2, y + 2, twist == 0 ? over : under).rect(x, y + 2, x + 2, y + 3, 0x38000000);
		}
		for (float x : new float[] {getX(), right - POST}) {
			all.rect(x, base - 3, x + POST, base + 6, 0xFF6B4A2F).rect(x, base - 3, x + POST, base - 2, 0xFFA07A50).rect(x + POST - 1, base - 2, x + POST, base + 6, 0xFF4A311E);
		}
		if (own) {
			float knot = left + (float) (usual / last) * room(), along = knot < middle ? (knot - getX()) / (middle - getX()) : (right - knot) / (right - middle);
			float x = Paint.snap(knot), y = base + Paint.snap(deep * along);
			all.rect(x - 1, y - 1, x + 2, y + 3, Paint.CREAM).rect(x - 1, y + 2, x + 2, y + 3, DARK);
		}
		float x = Paint.snap(middle - BLOCK / 2F), y = base + Paint.snap(deep) - SAG;
		Metal metal = off ? Metal.STONE : own ? Metal.COPPER : Metal.PATINA;
		all.rect(x + 1, y + 14, x + BLOCK - 1, y + 15, 0x40000000);
		metal.lay(all, x, y, BLOCK, 14, 1, 3, 0, !off && (isHovered() || dragging));
		all.rect(x + 4, y + 4, x + 5, y + 8, metal.edge).rect(x + 7, y + 4, x + 8, y + 8, metal.edge).show();
	}

	private void pull(double x) {
		mouse = Math.clamp(x, getX() + EDGE, getX() + EDGE + room());
		double near = (mouse - getX() - EDGE) / room() * last, knot = getX() + EDGE + usual / last * room();
		drag.accept(Math.clamp(Math.round(Math.abs(mouse - knot) < 3 ? usual : near), 0, last));
	}

	@Override
	protected void press(double x, double y) {
		double was = getX() + EDGE + place.at() * room();
		dragging = true;
		pull(x);
		reach.put(was - mouse);
	}

	@Override
	protected void onDrag(MouseButtonEvent event, double dx, double dy) {
		if (dragging) {
			pull(event.x());
			sag.kick(Math.clamp(dx * 0.15, -3, 3));
		}
	}

	@Override
	public void onRelease(MouseButtonEvent event) {
		if (dragging) {
			dragging = false;
			place.put((mouse + reach.at() - getX() - EDGE) / room());
			hum.kick(90);
			let.run();
		}
	}

	/** Влево и вправо — на двадцатую часть, с Shift — на одно деление. */
	@Override
	protected boolean key(KeyEvent event) {
		int way = event.isRight() ? 1 : event.isLeft() ? -1 : 0;
		if (way == 0) {
			return event.isSelection();
		}
		double now = at.getAsDouble();
		int step = event.hasShiftDown() ? 1 : Math.max(1, Math.round(last / 20F)), to = (int) (way > 0 ? Math.floor(now + step + 1e-6) : Math.ceil(now - step - 1e-6));
		drag.accept(Math.clamp(to, 0, last));
		sag.kick(2);
		let.run();
		return true;
	}

	@Override
	protected MutableComponent createNarrationMessage() {
		return Component.translatable("gui.narrate.slider", CommonComponents.optionNameValue(getMessage(), said.get()));
	}
}
