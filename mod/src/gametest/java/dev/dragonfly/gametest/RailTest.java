package dev.dragonfly.gametest;

import static dev.dragonfly.gametest.Shipyard.WIDE;
import static dev.dragonfly.gametest.Shipyard.check;
import static dev.dragonfly.gametest.Shipyard.fill;
import static dev.dragonfly.gametest.Shipyard.guest;
import static dev.dragonfly.gametest.Shipyard.inYard;
import static dev.dragonfly.gametest.Shipyard.launch;
import static dev.dragonfly.gametest.Shipyard.leave;
import static dev.dragonfly.gametest.Shipyard.live;
import static dev.dragonfly.gametest.Shipyard.near;
import static dev.dragonfly.gametest.Shipyard.open;
import static dev.dragonfly.gametest.Shipyard.put;
import static dev.dragonfly.gametest.Shipyard.steer;
import static dev.dragonfly.gametest.Shipyard.voyage;

import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.entity.Figure;
import dev.dragonfly.entity.Ride;
import dev.dragonfly.entity.Weight;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.entity.vehicle.minecart.MinecartFurnace;
import net.minecraft.world.entity.vehicle.minecart.MinecartHopper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.phys.Vec3;

/** Вагонетки на рельсах корабля и погрузка у причала. Сервер, без окна. */
public class RailTest {
	private static final int DECK = 3, Z = 11;
	/** Тяжесть у вагонетки и у кораблей, блоков за тик², и доля веса, что уходит на качение. */
	private static final double PULL = 1 / 64.0, GRAVITY = 9.81 / 400, DRAG = 0.05;
	/** Столько скорости остаётся у пустой вагонетки за тик. */
	private static final double KEEP = 0.96;

	/** Помост в три блока шириной, посередине — рельсы вдоль x. */
	private static void track(GameTestHelper test, int from, int to, Block under, Block rail) {
		fill(test, from, DECK, Z - 1, to, DECK, Z + 1, Blocks.OAK_PLANKS);
		fill(test, from, DECK, Z, to, DECK, Z, under);
		fill(test, from, DECK + 1, Z, to, DECK + 1, Z, rail);
	}

	/** Круг 9×5; рельсы игра соединяет сама. {@code power} — с ускорителями и горкой. */
	private static void circle(GameTestHelper test, int x, int z, boolean power) {
		fill(test, x, DECK, z, x + 8, DECK, z + 4, Blocks.OAK_PLANKS);
		for (int i = 0; i <= 8; i++) {
			rail(test, x + i, z, power && i >= 3 && i <= 5);
		}
		for (int i = 1; i <= 4; i++) {
			rail(test, x + 8, z + i, power && i == 2);
		}
		for (int i = 7; i >= 0; i--) {
			if (power && i == 4) {
				test.setBlock(x + i, DECK + 1, z + 4, Blocks.OAK_PLANKS);
				test.setBlock(x + i, DECK + 2, z + 4, Blocks.RAIL);
			} else {
				rail(test, x + i, z + 4, false);
			}
		}
		for (int i = 3; i >= 1; i--) {
			rail(test, x, z + i, power && i == 2);
		}
	}

	private static void rail(GameTestHelper test, int x, int z, boolean power) {
		if (power) {
			test.setBlock(x, DECK, z, Blocks.REDSTONE_BLOCK);
		}
		test.setBlock(x, DECK + 1, z, power ? Blocks.POWERED_RAIL : Blocks.RAIL);
	}

	private static <T extends AbstractMinecart> T cart(GameTestHelper test, EntityType<T> type, double x) {
		return test.spawn(type, new Vec3(x, DECK + 1.0625, Z + 0.5));
	}

	/** Место на палубе, от угла её коробки. */
	private static Vec3 place(ServerConstruct ship, Entity entity) {
		return Figure.sole(ship, entity).subtract(Vec3.atLowerCornerOf(ship.zero)).subtract(ship.box().getMinPosition());
	}

	/** Ставит туда, где на палубе это место: x от носа, рельсы — посередине. */
	private static void set(ServerConstruct ship, Entity cart, double x) {
		Vec3 corner = ship.box().getMinPosition();
		Vec3 at = Figure.feet(ship, cart, Vec3.atLowerCornerOf(ship.zero).add(corner).add(x, 1.0625, 1.5));
		cart.setPos(at.x, at.y, at.z);
		cart.setOldPosAndRot();
		cart.setDeltaMovement(Vec3.ZERO);
	}

	/** Вращение, которое за тик выправит корабль: вагонетка клонит его своим весом. */
	private static Vec3 upright(ServerConstruct ship) {
		Vec3 x = new Vec3(1, 0, 0), y = new Vec3(0, 1, 0);
		return ship.frame().turnOut(y).cross(y).add(0, ship.frame().turnOut(x).cross(x).y, 0).scale(20);
	}

	/** Как быстро она едет вдоль палубы, блоков за тик. */
	private static double speed(ServerConstruct ship, Entity cart) {
		return ship.frame().turnIn(cart.getDeltaMovement()).x;
	}

	/** Корабль ходит, кружится и качается, а вагонетка, которую он забрал с собой при спуске, стоит на выключенном ускорителе как вкопанная. */
	@GameTest(structure = WIDE, skyAccess = true, maxTicks = 200)
	public void a_dead_booster_holds_the_cart(GameTestHelper test) {
		track(test, 8, 14, Blocks.OAK_PLANKS, Blocks.POWERED_RAIL);
		AbstractMinecart cart = cart(test, EntityType.MINECART, 11.3);
		ServerConstruct ship = launch(test, 8, DECK, Z - 1);
		Vec3[] was = {null};
		double[] worst = {0};
		voyage(test, ship, t -> {
			// трогается корабль рывком, и на нём вагонетка чуть отстаёт
			if (t == 20) {
				check(test, Ride.host(cart) == ship && cart.isOnRails(), "вагонетка не на рельсах корабля");
				was[0] = place(ship, cart);
			} else if (t > 20) {
				worst[0] = Math.max(worst[0], place(ship, cart).distanceTo(was[0]));
				check(test, worst[0] < 0.005, "на тике %d вагонетка сдвинулась на %.4f", t, worst[0]);
			}
			if (t == 130) {
				System.out.printf("РЕЛЬСЫ: на стоянке сдвиг не больше %.5f%n", worst[0]);
				cart.discard();
				test.succeed();
			}
		});
	}

	/** Круг на берегу и такой же на корабле, который летит ровно: тик в тик одно и то же — повороты, горка, ускорители. */
	@GameTest(structure = WIDE, skyAccess = true, maxTicks = 300)
	public void a_ride_aboard_is_the_ride_ashore(GameTestHelper test) {
		open(test);
		circle(test, 6, 2, true);
		circle(test, 6, 14, true);
		ServerConstruct ship = launch(test, 6, DECK, 14);
		AbstractMinecart[] carts = {null, null};
		Vec3 ashore = Vec3.atLowerCornerOf(test.absolutePos(new BlockPos(6, DECK, 2)));
		double[] worst = {0, 0};
		live(test, ship, t -> {
			steer(test, ship, new Vec3(0.4, 0.3, 0.6), upright(ship));
			if (t == 5) {
				carts[0] = test.spawn(EntityType.MINECART, new Vec3(8.5, DECK + 1.0625, 2.5));
				carts[1] = test.spawn(EntityType.MINECART, new Vec3(8.5, DECK + 1.0625, 14.5));
				set(ship, carts[1], 2.5);
				Vec3 at = Figure.feet(ship, carts[1], Vec3.atLowerCornerOf(ship.zero).add(ship.box().getMinPosition()).add(2.5, 1.0625, 0.5));
				carts[1].setPos(at.x, at.y, at.z);
				carts[1].setOldPosAndRot();
				carts[0].setDeltaMovement(0.2, 0, 0);
				carts[1].setDeltaMovement(0.2, 0, 0);
			} else if (t > 5) {
				Vec3 one = carts[0].position().subtract(ashore), two = place(ship, carts[1]);
				worst[0] = Math.max(worst[0], one.distanceTo(two));
				worst[1] = Math.max(worst[1], one.y);
				check(test, one.distanceTo(two) < 0.003, "на тике %d на берегу в %s, на корабле в %s", t, one, two);
				near(test, "поворот на тике " + t, 0, Math.sin(Math.toRadians(carts[0].getYRot() - carts[1].getYRot())), 1e-3);
			}
			if (t == 250) {
				check(test, worst[1] > 2, "на горку вагонетка так и не въехала: %.3f", worst[1]);
				check(test, carts[0].getDeltaMovement().length() > 0.05, "вагонетка на берегу остановилась в %s", carts[0].position().subtract(ashore));
				System.out.printf("РЕЛЬСЫ: корабль и берег разошлись не больше чем на %.5f%n", worst[0]);
				carts[0].discard();
				carts[1].discard();
				test.succeed();
			}
		});
	}

	/** Крен: в два градуса вагонетка стоит, в десять — катится вниз ровно так, как тянет её тяжесть за вычетом качения. */
	@GameTest(structure = WIDE, skyAccess = true, maxTicks = 200)
	public void a_tilt_rolls_the_cart(GameTestHelper test) {
		open(test);
		track(test, 6, 16, Blocks.OAK_PLANKS, Blocks.RAIL);
		ServerConstruct ship = launch(test, 6, DECK, Z - 1);
		AbstractMinecart cart = cart(test, EntityType.MINECART, 11.5);
		double[] was = {0};
		live(test, ship, t -> {
			double spin = t <= 20 ? Math.toRadians(2) : t > 50 && t <= 70 ? Math.toRadians(8) : 0;
			steer(test, ship, Vec3.ZERO, new Vec3(0, 0, spin));
			if (t == 3) {
				set(ship, cart, 5.5);
			} else if (t == 25) {
				was[0] = place(ship, cart).x;
			} else if (t == 50) {
				near(test, "крен", 2, Math.toDegrees(Math.asin(ship.frame().turnOut(new Vec3(1, 0, 0)).y)), 0.1);
				near(test, "на пологой палубе она стоит", was[0], place(ship, cart).x, 0.02);
				near(test, "и не разгоняется", 0, speed(ship, cart), 1e-3);
			} else if (t == 75) {
				set(ship, cart, 7.5);
			} else if (t > 76 && t <= 95) {
				double sine = ship.frame().turnOut(new Vec3(1, 0, 0)).y, pull = PULL * (sine - DRAG);
				near(test, "скорость на тике " + t, -pull * KEEP * (1 - Math.pow(KEEP, t - 75)) / (1 - KEEP), speed(ship, cart), 1e-4);
				check(test, sine > 0.17, "палуба не накренилась: %.3f", sine);
			}
			if (t == 95) {
				cart.discard();
				test.succeed();
			}
		});
	}

	/** Корабль дёрнулся — вагонетка отстала; тронулся плавно — осталась на месте. */
	@GameTest(structure = WIDE, skyAccess = true, maxTicks = 200)
	public void a_jerk_leaves_the_cart_behind(GameTestHelper test) {
		open(test);
		track(test, 4, 12, Blocks.OAK_PLANKS, Blocks.RAIL);
		ServerConstruct ship = launch(test, 4, DECK, Z - 1);
		AbstractMinecart cart = cart(test, EntityType.MINECART, 9.5);
		double[] was = {0};
		boolean[] jerked = {false};
		live(test, ship, t -> {
			double gently = Math.min(Math.max(t - 10, 0) * 0.02, 0.8);
			steer(test, ship, new Vec3(t > 60 ? gently + 3 : gently, 0, 0), Vec3.ZERO);
			if (t == 3) {
				set(ship, cart, 5.5);
			} else if (t == 8) {
				was[0] = place(ship, cart).x;
			} else if (t > 8 && t <= 60) {
				near(test, "плавный ход, тик " + t, was[0], place(ship, cart).x, 1e-3);
			} else if (t > 60 && !jerked[0] && speed(ship, cart) != 0) {
				jerked[0] = true;
				near(test, "отстала", -PULL * (3 / 20.0 / GRAVITY - DRAG) * KEEP, speed(ship, cart), 1e-3);
			}
			if (t == 64) {
				check(test, jerked[0], "рывка вагонетка не заметила");
				cart.discard();
				test.succeed();
			}
		});
	}

	/** Рельсы причала кончаются у палубы, а рельсы корабля — у другого причала. Борта ни там, ни там для вагонетки не стена. */
	private static void ferry(GameTestHelper test, double up, double turn, double swell, int way) {
		open(test);
		track(test, 8, 14, Blocks.REDSTONE_BLOCK, Blocks.POWERED_RAIL);
		ServerConstruct ship = launch(test, 8, DECK, Z - 1);
		AbstractMinecart[] cart = {null};
		List<Construct> hosts = new ArrayList<>();
		double[] slowest = {1};
		live(test, ship, t -> {
			boolean berths = t <= 10;
			steer(test, ship, berths ? new Vec3(0.8, up * 2, 0) : new Vec3(0, swell * Math.cos((t - 10) * 0.4), 0), berths ? new Vec3(0, Math.toRadians(turn) * 2, 0) : Vec3.ZERO);
			if (t == 11) {
				track(test, 1, 7, Blocks.REDSTONE_BLOCK, Blocks.POWERED_RAIL);
				track(test, 16, 22, Blocks.REDSTONE_BLOCK, Blocks.POWERED_RAIL);
				cart[0] = cart(test, EntityType.MINECART, way > 0 ? 1.5 : 22.5);
				cart[0].setDeltaMovement(0.2 * way, 0, 0);
			} else if (t > 13) {
				Construct host = Ride.host(cart[0]);
				if (hosts.isEmpty() || hosts.getLast() != host) {
					hosts.add(host);
				}
				double x = cart[0].getX() - test.absolutePos(BlockPos.ZERO).getX(), speed = cart[0].getDeltaMovement().horizontalDistance();
				if (t > 20) {
					slowest[0] = Math.min(slowest[0], speed);
				}
				if (way > 0 ? x > 19 : x < 5) {
					List<Construct> all = new ArrayList<>();
					all.add(null);
					all.add(ship);
					all.add(null);
					check(test, hosts.equals(all), "путь её: %s", hosts);
					check(test, cart[0].isOnRails(), "сошла с рельсов");
					check(test, slowest[0] > 0.35, "на стыке затормозила до %.3f", slowest[0]);
					cart[0].discard();
					test.succeed();
				}
				check(test, t < 120, "застряла на %.2f, путь: %s, скорость %.3f", x, hosts, speed);
			}
		});
	}

	@GameTest(structure = WIDE, skyAccess = true, maxTicks = 200)
	public void a_cart_crosses_a_higher_ferry(GameTestHelper test) {
		ferry(test, 0.2, 3, 0, 1);
	}

	@GameTest(structure = WIDE, skyAccess = true, maxTicks = 200)
	public void a_cart_crosses_a_lower_ferry_in_a_swell(GameTestHelper test) {
		ferry(test, -0.15, -3, 1, -1);
	}

	/** Два корабля борт к борту: рельсы одного продолжают рельсы другого, а вместе они летят. */
	@GameTest(structure = WIDE, skyAccess = true, maxTicks = 200)
	public void a_cart_goes_from_ship_to_ship(GameTestHelper test) {
		open(test);
		track(test, 4, 10, Blocks.REDSTONE_BLOCK, Blocks.POWERED_RAIL);
		track(test, 12, 18, Blocks.REDSTONE_BLOCK, Blocks.POWERED_RAIL);
		ServerConstruct one = launch(test, 4, DECK, Z - 1), two = launch(test, 12, DECK, Z - 1);
		AbstractMinecart cart = cart(test, EntityType.MINECART, 5.5);
		live(test, two, t -> {
			Vec3 way = t > 10 ? new Vec3(1, 0.5, 1) : Vec3.ZERO;
			steer(test, one, way, Vec3.ZERO);
			steer(test, two, t <= 10 ? new Vec3(-1, 0.3, 0) : way, Vec3.ZERO);
			if (t == 3) {
				set(one, cart, 1.5);
			} else if (t == 11) {
				check(test, Ride.host(cart) == one, "вагонетка не на первом корабле");
				cart.setDeltaMovement(cart.getDeltaMovement().add(0.2, 0, 0));
			} else if (t > 20 && Ride.host(cart) == two && place(two, cart).x > 3) {
				check(test, cart.isOnRails() && speed(two, cart) > 0.35, "сошла с рельсов или встала: %.3f", speed(two, cart));
				cart.discard();
				test.succeed();
			}
			check(test, t < 100, "застряла: %s", place(one, cart));
		});
	}

	/** Датчик под вагонеткой зажигает лампу, а вагонетка с воронкой берёт из сундука над путями — на корабле, который кружится в полёте. */
	@GameTest(structure = WIDE, skyAccess = true, maxTicks = 200)
	public void rails_and_chests_work_aboard(GameTestHelper test) {
		open(test);
		track(test, 8, 14, Blocks.OAK_PLANKS, Blocks.POWERED_RAIL);
		test.setBlock(9, DECK + 1, Z, Blocks.DETECTOR_RAIL);
		test.setBlock(9, DECK, Z, Blocks.REDSTONE_LAMP);
		fill(test, 12, DECK + 1, Z + 1, 12, DECK + 2, Z + 1, Blocks.OAK_PLANKS);
		test.setBlock(12, DECK + 2, Z, Blocks.CHEST);
		((Container) test.getLevel().getBlockEntity(test.absolutePos(new BlockPos(12, DECK + 2, Z)))).setItem(0, new ItemStack(Items.DIAMOND, 5));
		ServerConstruct ship = launch(test, 8, DECK, Z - 1);
		ServerLevel level = test.getLevel();
		BlockPos lamp = inYard(test, ship, 9, DECK, Z), chest = inYard(test, ship, 12, DECK + 2, Z);
		AbstractMinecart[] cart = {null};
		MinecartHopper[] hopper = {null};
		live(test, ship, t -> {
			steer(test, ship, new Vec3(0.5, 0.2, 0.3), new Vec3(0, 0.3, 0));
			if (t == 10) {
				check(test, !level.getBlockState(lamp).getValue(RedstoneLampBlock.LIT), "лампа горит сама");
				cart[0] = cart(test, EntityType.MINECART, 9.5);
				hopper[0] = cart(test, EntityType.HOPPER_MINECART, 12.5);
				set(ship, cart[0], 1.5);
				set(ship, hopper[0], 4.5);
			} else if (t == 30) {
				check(test, level.getBlockState(lamp).getValue(RedstoneLampBlock.LIT), "датчик вагонетку не заметил");
				cart[0].discard();
			} else if (t == 80) {
				check(test, !level.getBlockState(lamp).getValue(RedstoneLampBlock.LIT), "вагонетки нет, а лампа горит");
				int left = ((Container) level.getBlockEntity(chest)).countItem(Items.DIAMOND), taken = hopper[0].countItem(Items.DIAMOND);
				check(test, left == 0 && taken == 5, "в сундуке осталось %d, в вагонетке %d", left, taken);
				hopper[0].discard();
				test.succeed();
			}
		});
	}

	/** Вагонетка подбирает свинью, а на активаторе высаживает её на палубу. Корабль при этом развёрнут на четверть. */
	@GameTest(structure = WIDE, skyAccess = true, maxTicks = 200)
	public void a_pig_takes_a_ride(GameTestHelper test) {
		open(test);
		track(test, 6, 16, Blocks.OAK_PLANKS, Blocks.RAIL);
		test.setBlock(6, DECK, Z, Blocks.REDSTONE_BLOCK);
		fill(test, 14, DECK, Z, 15, DECK, Z, Blocks.REDSTONE_BLOCK);
		fill(test, 14, DECK + 1, Z, 15, DECK + 1, Z, Blocks.ACTIVATOR_RAIL);
		ServerConstruct ship = launch(test, 6, DECK, Z - 1);
		AbstractMinecart cart = cart(test, EntityType.MINECART, 7.5);
		Mob pig = test.spawnWithNoFreeWill(EntityType.PIG, new Vec3(10.5, DECK + 1, Z + 0.5));
		boolean[] rode = {false};
		live(test, ship, t -> {
			steer(test, ship, new Vec3(0, 0.2, 0), t <= 30 ? new Vec3(0, Math.PI / 3, 0) : Vec3.ZERO);
			if (t == 33) {
				set(ship, cart, 1.5);
			} else if (t == 35) {
				check(test, Ride.host(pig) == ship && Ride.host(cart) == ship, "свинья на корабле — %s, вагонетка — %s", Ride.host(pig) == ship, Ride.host(cart) == ship);
				cart.setDeltaMovement(ship.frame().turnOut(new Vec3(0.39, 0, 0)));
			} else if (t > 35) {
				rode[0] |= pig.getVehicle() == cart;
				if (rode[0] && pig.getVehicle() == null) {
					Vec3 out = place(ship, pig), at = place(ship, cart);
					check(test, at.x > 7.9, "высадила до активатора, в %s", at);
					check(test, Ride.host(pig) == ship && out.distanceTo(at) < 2.5 && out.y > 0.9, "свинья в %s, вагонетка в %s", out, at);
					cart.discard();
					pig.discard();
					test.succeed();
				}
			}
			check(test, t < 100, "свинья %s, вагонетка в %s", rode[0] ? "не вышла" : "не села", place(ship, cart));
		});
	}

	/** Налетев на стоящую, вагонетка толкает её, как и на земле. */
	@GameTest(structure = WIDE, skyAccess = true, maxTicks = 200)
	public void carts_push_each_other(GameTestHelper test) {
		open(test);
		track(test, 6, 16, Blocks.OAK_PLANKS, Blocks.RAIL);
		ServerConstruct ship = launch(test, 6, DECK, Z - 1);
		AbstractMinecart one = cart(test, EntityType.MINECART, 7.5), two = cart(test, EntityType.CHEST_MINECART, 11.5);
		live(test, ship, t -> {
			steer(test, ship, new Vec3(0, 0.2, 0), t <= 30 ? new Vec3(0, Math.PI / 3, 0) : Vec3.ZERO);
			if (t == 33) {
				set(ship, one, 1.5);
				set(ship, two, 5.5);
			} else if (t == 35) {
				near(test, "вторая стоит", 5.5, place(ship, two).x, 0.01);
				one.setDeltaMovement(ship.frame().turnOut(new Vec3(0.39, 0, 0)));
			} else if (t == 80) {
				Vec3 at = place(ship, two), first = place(ship, one);
				check(test, at.x > 6.2 && Math.abs(at.z - 1.5) < 0.01, "вторую не толкнули: %s", at);
				check(test, first.x < at.x - 0.9, "проехала насквозь: %s и %s", first, at);
				one.discard();
				two.discard();
				test.succeed();
			}
		});
	}

	/** Вагонетка с печью объезжает круг, хотя корабль под ней разворачивается: тянет она вдоль своих рельсов. */
	@GameTest(structure = WIDE, skyAccess = true, maxTicks = 400)
	public void a_furnace_keeps_its_way(GameTestHelper test) {
		open(test);
		circle(test, 7, 9, false);
		ServerConstruct ship = launch(test, 7, DECK, 9);
		MinecartFurnace cart = test.spawn(EntityType.FURNACE_MINECART, new Vec3(9.5, DECK + 1.0625, 9.5));
		int[] corner = {0};
		live(test, ship, t -> {
			steer(test, ship, new Vec3(0, 0.1, 0), new Vec3(0, 0.6, 0));
			if (t == 5) {
				Vec3 at = Figure.feet(ship, cart, Vec3.atLowerCornerOf(ship.zero).add(ship.box().getMinPosition()).add(2.5, 1.0625, 0.5));
				cart.setPos(at.x, at.y, at.z);
				check(test, cart.addFuel(at.subtract(ship.frame().turnOut(new Vec3(1, 0, 0))), new ItemStack(Items.COAL)), "уголь не взяла");
			} else if (t > 5) {
				Vec3 at = place(ship, cart);
				boolean there = switch (corner[0] % 4) {
					case 0 -> at.x > 7.5 && at.z < 1.5;
					case 1 -> at.x > 7.5 && at.z > 3.5;
					case 2 -> at.x < 1.5 && at.z > 3.5;
					default -> at.x < 1.5 && at.z < 1.5;
				};
				if (there && ++corner[0] == 6) {
					cart.discard();
					test.succeed();
				}
				check(test, t < 380, "проехала углов: %d, сейчас в %s, едет %s, тянет %s", corner[0], at, cart.getDeltaMovement(), cart.push);
			}
		});
	}

	/** Седок наклоняется вперёд — и вагонетка трогается туда, куда он смотрит в мире, как бы ни стоял корабль. */
	@GameTest(structure = WIDE, skyAccess = true, maxTicks = 200)
	public void a_rider_sets_off(GameTestHelper test) {
		open(test);
		track(test, 6, 16, Blocks.OAK_PLANKS, Blocks.RAIL);
		ServerConstruct ship = launch(test, 6, DECK, Z - 1);
		AbstractMinecart cart = cart(test, EntityType.MINECART, 9.5);
		ServerPlayer player = guest(test, GameType.CREATIVE);
		live(test, ship, t -> {
			steer(test, ship, new Vec3(0, 0.2, 0), t <= 30 ? new Vec3(0, Math.PI / 3, 0) : Vec3.ZERO);
			player.connection.tick();
			if (t == 33) {
				set(ship, cart, 3.5);
			} else if (t == 35) {
				put(player, cart.position().add(0, 1, 0));
				check(test, player.startRiding(cart), "не сел");
				Vec3 look = ship.frame().turnOut(new Vec3(1, 0, 0));
				player.setYRot((float) Math.toDegrees(Math.atan2(-look.x, look.z)));
				player.setLastClientInput(new Input(true, false, false, false, false, false, false));
			} else if (t == 90) {
				double went = place(ship, cart).x - 3.5;
				check(test, went > 0.5, "проехала %.3f", went);
				leave(player);
				cart.discard();
				test.succeed();
			}
		});
	}

	/** Корабль проходит под балкой, до которой достаёт вагонетка: балка держит её, а палуба уезжает из-под неё. В балку она не входит. */
	@GameTest(structure = WIDE, skyAccess = true, maxTicks = 200)
	public void a_low_beam_sweeps_the_cart_off(GameTestHelper test) {
		open(test);
		track(test, 4, 10, Blocks.OAK_PLANKS, Blocks.RAIL);
		ServerConstruct ship = launch(test, 4, DECK, Z - 1);
		AbstractMinecart cart = cart(test, EntityType.MINECART, 8.5);
		live(test, ship, t -> {
			steer(test, ship, t <= 5 ? new Vec3(0, -1, 0) : new Vec3(Math.min((t - 5) * 0.05, 2), 0, 0), Vec3.ZERO);
			if (t == 3) {
				set(ship, cart, 4.5);
			} else if (t == 5) {
				fill(test, 13, DECK + 1, Z - 3, 13, DECK + 1, Z + 3, Blocks.STONE);
			} else if (t > 5) {
				check(test, test.getLevel().noBlockCollision(cart, cart.getBoundingBox().deflate(0.25)), "на тике %d она в балке: %s", t, cart.position());
				double beam = test.absolutePos(new BlockPos(13, 0, 0)).getX();
				if (ship.bounds().minX > beam + 1.5) {
					check(test, Ride.host(cart) != ship, "она всё ещё на корабле: %s", cart.position());
					cart.discard();
					test.succeed();
				}
			}
			check(test, t < 190, "корабль застрял: %s", ship.bounds());
		});
	}

	/** Рельсы корабля смотрят в стену берега: вагонетка упирается в неё, а не въезжает. */
	@GameTest(structure = WIDE, skyAccess = true, maxTicks = 200)
	public void a_wall_ashore_stops_the_cart(GameTestHelper test) {
		open(test);
		track(test, 6, 14, Blocks.OAK_PLANKS, Blocks.RAIL);
		ServerConstruct ship = launch(test, 6, DECK, Z - 1);
		AbstractMinecart cart = cart(test, EntityType.MINECART, 10.5);
		double wall = test.absolutePos(new BlockPos(15, 0, 0)).getX();
		live(test, ship, t -> {
			steer(test, ship, t <= 5 ? new Vec3(-0.8, 0, 0) : Vec3.ZERO, Vec3.ZERO);
			if (t == 3) {
				set(ship, cart, 5.5);
			} else if (t == 6) {
				fill(test, 15, DECK, Z - 1, 15, DECK + 2, Z + 1, Blocks.STONE);
				cart.setDeltaMovement(0.39, 0, 0);
			} else if (t > 6) {
				double front = cart.getBoundingBox().maxX;
				check(test, front < wall + 0.2 + 1e-6, "на тике %d она в стене: %.3f", t, front - wall);
				if (t == 40) {
					check(test, front > wall - 0.3 && cart.getDeltaMovement().length() < 0.01, "до стены не доехала: %.3f", front - wall);
					cart.discard();
					test.succeed();
				}
			}
		});
	}

	/** Вагонетка давит на корабль своим весом. */
	@GameTest(structure = WIDE, skyAccess = true, maxTicks = 100)
	public void a_cart_weighs_on_the_ship(GameTestHelper test) {
		fill(test, 9, DECK, Z, 13, DECK, Z, Blocks.WHITE_WOOL);
		fill(test, 9, DECK + 1, Z, 13, DECK + 1, Z, Blocks.RAIL);
		ServerConstruct ship = launch(test, 9, DECK, Z);
		AbstractMinecart cart = cart(test, EntityType.MINECART, 11.5);
		double[] alone = {0};
		live(test, ship, t -> {
			if (t == 5) {
				near(test, "вагонетка стоит на рельсах", 2.5, place(ship, cart).x, 0.05);
				double heavier = Weight.of(cart) / ship.mass() * 9.81 * 0.05;
				near(test, "её вес", heavier, alone[0] - ship.velocity().y, heavier * 0.05);
				test.succeed();
			}
			if (t == 3) {
				alone[0] = ship.velocity().y;
				Vec3 at = Figure.feet(ship, cart, Vec3.atLowerCornerOf(ship.zero).add(ship.box().getMinPosition()).add(2.5, 1.0625, 0.5));
				cart.setPos(at.x, at.y, at.z);
			} else if (t < 3) {
				cart.setPos(cart.position().add(0, 3, 0));
			}
			steer(test, ship, Vec3.ZERO, Vec3.ZERO);
		});
	}

	/** Погрузка у причала: его воронка разгружает сундук корабля, а воронка корабля складывает в сундук причала. */
	@GameTest(structure = WIDE, skyAccess = true, maxTicks = 300)
	public void hoppers_load_across_the_quay(GameTestHelper test) {
		open(test);
		fill(test, 9, DECK + 1, 8, 13, DECK + 1, 14, Blocks.OAK_PLANKS);
		test.setBlock(8, DECK + 1, 9, Blocks.CHEST);
		test.setBlock(8, DECK + 1, 13, Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING, Direction.WEST));
		ServerLevel level = test.getLevel();
		((Container) level.getBlockEntity(test.absolutePos(new BlockPos(8, DECK + 1, 9)))).setItem(0, new ItemStack(Items.DIAMOND, 6));
		((Container) level.getBlockEntity(test.absolutePos(new BlockPos(8, DECK + 1, 13)))).setItem(0, new ItemStack(Items.EMERALD, 6));
		ServerConstruct ship = launch(test, 9, DECK + 1, 8);
		BlockPos aboard = inYard(test, ship, 8, DECK + 1, 9), hopper = inYard(test, ship, 8, DECK + 1, 13);
		BlockPos below = test.absolutePos(new BlockPos(8, DECK - 1, 9)), beside = test.absolutePos(new BlockPos(7, DECK + 1, 13));
		live(test, ship, t -> {
			steer(test, ship, t <= 5 ? new Vec3(0.4, 0.8, 0) : new Vec3(0, 0.4 * Math.cos(t * 0.3), 0), Vec3.ZERO);
			if (t == 6) {
				test.setBlock(8, DECK - 1, 9, Blocks.CHEST);
				test.setBlock(8, DECK, 9, Blocks.HOPPER);
				test.setBlock(7, DECK + 1, 13, Blocks.BARREL);
			} else if (t == 120) {
				int left = ((Container) level.getBlockEntity(aboard)).countItem(Items.DIAMOND), ashore = ((Container) level.getBlockEntity(below)).countItem(Items.DIAMOND);
				int kept = ((Container) level.getBlockEntity(hopper)).countItem(Items.EMERALD), sent = ((Container) level.getBlockEntity(beside)).countItem(Items.EMERALD);
				check(test, left == 0 && ashore == 6, "алмазы: на корабле %d, на берегу %d", left, ashore);
				check(test, kept == 0 && sent == 6, "изумруды: на корабле %d, на берегу %d", kept, sent);
				test.succeed();
			}
		});
	}
}
