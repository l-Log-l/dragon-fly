package dev.dragonfly.gametest;

import static dev.dragonfly.gametest.Shipyard.assemble;
import static dev.dragonfly.gametest.Shipyard.born;
import static dev.dragonfly.gametest.Shipyard.check;
import static dev.dragonfly.gametest.Shipyard.fill;
import static dev.dragonfly.gametest.Shipyard.guest;
import static dev.dragonfly.gametest.Shipyard.inYard;
import static dev.dragonfly.gametest.Shipyard.leave;
import static dev.dragonfly.gametest.Shipyard.look;
import static dev.dragonfly.gametest.Shipyard.near;
import static dev.dragonfly.gametest.Shipyard.put;
import static dev.dragonfly.gametest.Shipyard.steer;
import static dev.dragonfly.gametest.Shipyard.voyage;

import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.Sight;
import dev.dragonfly.entity.Figure;
import dev.dragonfly.entity.Ride;
import dev.dragonfly.entity.Visit;
import dev.dragonfly.yard.Yard;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.PressurePlateBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

/** Блоки конструкций и те, кто с ними имеет дело: руки, стрелы, песок, поршни, сон. Сервер, без окна. */
public class InteractTest {
	private static void use(ServerPlayer player, BlockHitResult hit) {
		player.connection.handleUseItemOn(new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND, Sight.inYard(player.level(), hit), 1));
	}

	private static List<ItemEntity> items(ServerConstruct deck, Item item) {
		return deck.level().getEntitiesOfClass(ItemEntity.class, deck.bounds().inflate(3), entity -> entity.getItem().is(item));
	}

	private static int count(ServerConstruct deck, Block block) {
		int count = 0;
		for (BlockPos pos : BlockPos.betweenClosed(deck.zero.offset(-6, -6, -6), deck.zero.offset(6, 6, 6))) {
			count += deck.level().getBlockState(pos).is(block) ? 1 : 0;
		}
		return count;
	}

	/** Сундук на летящей и кружащейся палубе открывается, как любой другой, и не захлопывается, пока игрок рядом. */
	@GameTest(maxTicks = 200)
	public void a_chest_stays_open_in_flight(GameTestHelper test) {
		fill(test, 1, 3, 1, 5, 3, 5, Blocks.OAK_PLANKS);
		test.setBlock(2, 4, 2, Blocks.CHEST);
		ServerConstruct deck = assemble(test, 1, 3, 1, 5, 4, 5);
		ServerPlayer[] player = {null};
		BlockPos[] chest = {null};
		Vec3[] spot = {null};
		voyage(test, deck, t -> {
			if (t == 1) {
				chest[0] = inYard(test, deck, 2, 4, 2);
				spot[0] = deck.toYard(test.absoluteVec(new Vec3(4.5, 4, 4.5)));
				player[0] = guest(test, GameType.SURVIVAL);
				put(player[0], deck.toWorld(spot[0]));
			} else {
				player[0].connection.tick();
			}
			if (t == 40) {
				Vec3 at = player[0].position();
				near(test, "игрок едет с палубой", 0, Figure.sole(deck, player[0]).distanceTo(spot[0]), 1e-3);
				BlockHitResult hit = look(player[0], deck.toWorld(Vec3.atCenterOf(chest[0])));
				check(test, hit.getBlockPos().equals(chest[0]), "видит %s, а не сундук %s", hit.getBlockPos(), chest[0]);
				check(test, hit.getLocation().distanceTo(at) < 5, "точка встречи не в мире: %s", hit.getLocation());
				use(player[0], hit);
				check(test, player[0].containerMenu instanceof ChestMenu, "сундук не открылся");
				check(test, player[0].position() == at, "после визита игрок не на месте: %s, был %s", player[0].position(), at);
			} else if (t == 120) {
				check(test, player[0].containerMenu instanceof ChestMenu, "сундук захлопнулся");
				check(test, ChestBlockEntity.getOpenCount(test.getLevel(), chest[0]) == 1, "у сундука %d гостей", ChestBlockEntity.getOpenCount(test.getLevel(), chest[0]));
				put(player[0], deck.toWorld(spot[0]).add(0, 12, 0));
			} else if (t == 130) {
				check(test, player[0].containerMenu == player[0].inventoryMenu, "открыт за 12 блоков");
				check(test, ChestBlockEntity.getOpenCount(test.getLevel(), chest[0]) == 0, "крышка не закрылась");
				leave(player[0]);
				test.succeed();
			}
		});
	}

	/** Ступени на повёрнутой палубе встают лицом туда, куда смотрел игрок; в свинью и в саму палубу блок не поставить. */
	@GameTest(maxTicks = 120)
	public void a_block_is_placed_on_a_turned_deck(GameTestHelper test) {
		fill(test, 1, 3, 1, 5, 3, 5, Blocks.OAK_PLANKS);
		ServerConstruct deck = assemble(test, 1, 3, 1, 5, 3, 5);
		ServerPlayer[] player = {null};
		Entity[] pig = {null};
		BlockPos[] cell = {null, null};
		voyage(test, deck, t -> {
			if (t == 1) {
				cell[0] = inYard(test, deck, 3, 3, 3);
				cell[1] = inYard(test, deck, 1, 3, 1);
				player[0] = guest(test, GameType.CREATIVE);
				put(player[0], test.absoluteVec(new Vec3(4.9, 4, 4.7)));
				pig[0] = test.spawnWithNoFreeWill(EntityType.PIG, new Vec3(1.5, 4.05, 1.5));
			} else {
				player[0].connection.tick();
			}
			if (t == 45) {
				player[0].setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.OAK_STAIRS, 8));
				BlockHitResult hit = look(player[0], deck.toWorld(Vec3.upFromBottomCenterOf(cell[0], 1)));
				check(test, hit.getBlockPos().equals(cell[0]) && hit.getDirection() == Direction.UP, "видит %s %s", hit.getBlockPos(), hit.getDirection());
				Vec3 way = deck.frame().turnIn(player[0].getLookAngle());
				Vec3 at = player[0].position();
				use(player[0], hit);
				BlockState placed = test.getLevel().getBlockState(cell[0].above());
				check(test, placed.is(Blocks.OAK_STAIRS), "поставлено %s", placed);
				check(test, placed.getValue(StairBlock.FACING) == Direction.getApproximateNearest(way.x, 0, way.z), "ступени смотрят на %s, а игрок — вдоль %s", placed.getValue(StairBlock.FACING), way);
				check(test, player[0].position() == at, "после визита игрок не на месте");

				hit = look(player[0], deck.toWorld(Vec3.upFromBottomCenterOf(cell[1], 1)));
				use(player[0], new BlockHitResult(hit.getLocation(), Direction.UP, cell[1], false));
				check(test, test.getLevel().getBlockState(cell[1].above()).isAir(), "блок поставлен в свинью");
				BlockState stone = Blocks.STONE.defaultBlockState();
				BlockPos inside = BlockPos.containing(deck.toWorld(Vec3.atCenterOf(cell[0])));
				check(test, !test.getLevel().isUnobstructed(stone, inside, CollisionContext.empty()), "блок мира встаёт внутрь палубы");
				check(test, test.getLevel().isUnobstructed(stone, inside.above(4), CollisionContext.empty()), "блок мира не встаёт над палубой");
				pig[0].discard();
				leave(player[0]);
				test.succeed();
			}
		});
	}

	/** Сломали сундук на лету — он и его содержимое выпали в мир и летят вместе с палубой. Никого не вышвырнуло: сундука там уже нет. */
	@GameTest(maxTicks = 120)
	public void a_broken_chest_spills_into_the_world(GameTestHelper test) {
		fill(test, 1, 3, 1, 5, 3, 5, Blocks.OAK_PLANKS);
		test.setBlock(3, 4, 3, Blocks.CHEST);
		for (int slot = 0; slot < 27; slot++) {
			test.getBlockEntity(new BlockPos(3, 4, 3), BaseContainerBlockEntity.class).setItem(slot, new ItemStack(Items.DIAMOND_SWORD));
		}
		ServerConstruct deck = assemble(test, 1, 3, 1, 5, 4, 5);
		ServerPlayer[] player = {null};
		BlockPos[] chest = {null};
		voyage(test, deck, t -> {
			if (t == 1) {
				chest[0] = inYard(test, deck, 3, 4, 3);
				player[0] = guest(test, GameType.SURVIVAL);
				put(player[0], test.absoluteVec(new Vec3(1.5, 4, 1.5)));
			} else {
				player[0].connection.tick();
			}
			if (t == 40) {
				check(test, player[0].gameMode.destroyBlock(chest[0]), "сундук не сломан");
				put(player[0], player[0].position().add(0, 30, 0));
			} else if (t == 42) {
				List<ItemEntity> swords = items(deck, Items.DIAMOND_SWORD);
				check(test, swords.size() == 27, "мечей выпало %d", swords.size());
				for (ItemEntity sword : swords) {
					// игра разбрасывает содержимое не быстрее 0,115 блока за тик по каждой оси; ход палубы вещь несёт отдельно
					double speed = sword.getDeltaMovement().horizontalDistance();
					check(test, speed < 0.115 * Math.sqrt(2) && Ride.host(sword) == deck, "меч вылетел со скоростью %.3f", speed);
				}
			} else if (t == 70) {
				List<ItemEntity> swords = items(deck, Items.DIAMOND_SWORD), chests = items(deck, Items.CHEST);
				// изредка один долетает до края и падает за борт — как и в мире с маленькой площадки
				check(test, swords.size() >= 25, "мечей у палубы: %d", swords.size());
				check(test, chests.size() == 1, "сундуков у палубы: %s", chests);
				for (ItemEntity sword : swords) {
					check(test, !Yard.contains(sword.getX()) && Ride.host(sword) == deck, "меч не с палубой: %s", sword);
				}
				swords.forEach(Entity::discard);
				chests.forEach(Entity::discard);
				leave(player[0]);
				test.succeed();
			}
		});
	}

	/** Плита на наклонной палубе чувствует, что на неё встали и что с неё ушли. */
	@GameTest(maxTicks = 200)
	public void a_plate_works_on_a_tilted_deck(GameTestHelper test) {
		fill(test, 1, 3, 1, 5, 3, 5, Blocks.STONE);
		test.setBlock(3, 4, 3, Blocks.STONE_PRESSURE_PLATE);
		ServerConstruct deck = assemble(test, 1, 3, 1, 5, 4, 5);
		Entity[] pig = {null};
		BlockPos[] plate = {null};
		int[] tick = {0, 0};
		test.onEachTick(() -> {
			if (!born(deck)) {
				return;
			}
			int t = ++tick[0];
			steer(test, deck, Vec3.ZERO, t > 2 && t <= 14 ? new Vec3(0.5, 0, 0) : Vec3.ZERO);
			if (t == 1) {
				plate[0] = inYard(test, deck, 3, 4, 3);
			} else if (t == 20) {
				near(test, "наклон", Math.cos(0.3), deck.frame().turnOut(new Vec3(0, 1, 0)).y, 0.02);
				check(test, !test.getLevel().getBlockState(plate[0]).getValue(PressurePlateBlock.POWERED), "плита нажата сама");
				Vec3 at = deck.toWorld(Vec3.atBottomCenterOf(plate[0])).add(0, 0.2, 0);
				pig[0] = test.spawnWithNoFreeWill(EntityType.PIG, test.relativeVec(at));
			} else if (t == 40) {
				check(test, test.getLevel().getBlockState(plate[0]).getValue(PressurePlateBlock.POWERED), "плита не нажалась под свиньёй %s", deck.toYard(pig[0].position()));
			} else if (t == 80) {
				check(test, test.getLevel().getBlockState(plate[0]).getValue(PressurePlateBlock.POWERED), "плита отжалась под свиньёй");
				pig[0].discard();
			} else if (t == 110) {
				check(test, !test.getLevel().getBlockState(plate[0]).getValue(PressurePlateBlock.POWERED), "плита не отжалась");
				test.succeed();
			}
		});
	}

	/** Стрела застревает в летящей палубе и едет с ней намертво; сломали блок — падает. */
	@GameTest(maxTicks = 160)
	public void an_arrow_sticks_and_rides(GameTestHelper test) {
		fill(test, 1, 3, 1, 5, 3, 5, Blocks.OAK_PLANKS);
		ServerConstruct deck = assemble(test, 1, 3, 1, 5, 3, 5);
		Arrow[] arrow = {null};
		Vec3[] place = {null};
		double[] worst = {0};
		voyage(test, deck, t -> {
			if (t == 20) {
				Vec3 at = deck.bounds().getCenter().add(0, 3, 0);
				arrow[0] = new Arrow(test.getLevel(), at.x, at.y, at.z, new ItemStack(Items.ARROW), null);
				arrow[0].setDeltaMovement(0, -1.5, 0);
				test.getLevel().addFreshEntity(arrow[0]);
			} else if (t == 30) {
				check(test, arrow[0].isInGround(), "стрела не застряла: %s, палуба %s", arrow[0].position(), deck.bounds());
				place[0] = deck.toYard(arrow[0].position());
				near(test, "высота стрелы над палубой", deck.zero.getY() + deck.box().maxY, place[0].y, 0.12);
			} else if (t > 30 && t <= 80) {
				worst[0] = Math.max(worst[0], deck.toYard(arrow[0].position()).distanceTo(place[0]));
				check(test, arrow[0].isInGround(), "стрела выпала на тике %d", t);
			}
			if (t == 80) {
				near(test, "стрела едет с палубой", 0, worst[0], 1e-4);
				Vec3 under = place[0].add(deck.frame().turnIn(new Vec3(0, -0.2, 0)));
				test.getLevel().destroyBlock(BlockPos.containing(under), false);
			} else if (t == 90) {
				check(test, deck.toYard(arrow[0].position()).y < place[0].y - 0.5, "стрела висит в воздухе: %s", deck.toYard(arrow[0].position()));
				arrow[0].discard();
				test.succeed();
			}
		});
	}

	/** Песок, упавший на летящую палубу, становится её блоком. */
	@GameTest(maxTicks = 160)
	public void sand_lands_on_a_deck(GameTestHelper test) {
		fill(test, 1, 2, 1, 5, 2, 5, Blocks.STONE);
		ServerConstruct deck = assemble(test, 1, 2, 1, 5, 2, 5);
		FallingBlockEntity[] sand = {null};
		voyage(test, deck, t -> {
			if (t == 30) {
				sand[0] = FallingBlockEntity.fall(test.getLevel(), BlockPos.containing(deck.bounds().getCenter()).above(4), Blocks.SAND.defaultBlockState());
			} else if (t > 30 && sand[0].isRemoved()) {
				check(test, count(deck, Blocks.SAND) == 1, "песка на палубе: %d, предметом: %s", count(deck, Blocks.SAND), items(deck, Items.SAND));
				check(test, items(deck, Items.SAND).isEmpty(), "песок выпал предметом");
				test.succeed();
			}
		});
	}

	/** Корабль перевернулся: песок и наковальня с палубы ссыпались, а на днище, которое теперь сверху, стоят, и упавшее туда ложится. */
	@GameTest(maxTicks = 200, structure = Shipyard.WIDE)
	public void what_falls_knows_where_down_is(GameTestHelper test) {
		Shipyard.open(test);
		fill(test, 8, 8, 8, 14, 8, 14, Blocks.STONE);
		fill(test, 11, 9, 11, 11, 10, 11, Blocks.SAND);
		test.setBlock(9, 9, 9, Blocks.ANVIL);
		ServerConstruct deck = assemble(test, 8, 8, 8, 14, 10, 14);
		BlockPos[] bottom = {null};
		Shipyard.live(test, deck, t -> {
			steer(test, deck, Vec3.ZERO, t > 20 && deck.frame().upright() > -0.999 ? new Vec3(Math.PI, 0, 0) : Vec3.ZERO);
			if (t == 1) {
				bottom[0] = inYard(test, deck, 11, 7, 11);
			} else if (t == 20) {
				check(test, count(deck, Blocks.SAND) == 2 && count(deck, Blocks.ANVIL) == 1, "на ровной палубе песка %d, наковален %d", count(deck, Blocks.SAND), count(deck, Blocks.ANVIL));
			} else if (t == 50) {
				check(test, deck.frame().upright() < -0.99, "не перевернулся: %.3f", deck.frame().upright());
				check(test, count(deck, Blocks.SAND) + count(deck, Blocks.ANVIL) == 0, "под палубой висят: песок %d, наковальни %d", count(deck, Blocks.SAND), count(deck, Blocks.ANVIL));
				test.getLevel().setBlockAndUpdate(bottom[0], Blocks.ANVIL.defaultBlockState());
				test.getLevel().setBlockAndUpdate(bottom[0].east(), Blocks.SAND.defaultBlockState());
				test.getLevel().setBlockAndUpdate(bottom[0].east().below(), Blocks.SAND.defaultBlockState());
				FallingBlockEntity.fall(test.getLevel(), BlockPos.containing(deck.bounds().getCenter()).offset(-2, 5, 0), Blocks.GRAVEL.defaultBlockState());
			} else if (t == 90) {
				check(test, count(deck, Blocks.ANVIL) == 1 && count(deck, Blocks.SAND) == 2, "на днище осталось: наковален %d, песка %d", count(deck, Blocks.ANVIL), count(deck, Blocks.SAND));
				check(test, count(deck, Blocks.GRAVEL) == 1, "гравия на днище: %d, предметом: %s", count(deck, Blocks.GRAVEL), items(deck, Items.GRAVEL));
				test.succeed();
			}
		});
	}

	/** Огонь на палубе жжёт, паутина держит. */
	@GameTest(maxTicks = 100)
	public void fire_burns_and_a_web_holds(GameTestHelper test) {
		fill(test, 1, 3, 1, 5, 3, 5, Blocks.NETHERRACK);
		test.setBlock(2, 4, 2, Blocks.FIRE);
		test.setBlock(4, 4, 4, Blocks.COBWEB);
		ServerConstruct deck = assemble(test, 1, 3, 1, 5, 4, 5);
		BlockPos[] cell = {null, null};
		Entity[] pigs = {null, null};
		voyage(test, deck, t -> {
			if (t == 1) {
				cell[0] = inYard(test, deck, 2, 4, 2);
				cell[1] = inYard(test, deck, 4, 4, 4);
			} else if (t == 30) {
				pigs[0] = test.spawnWithNoFreeWill(EntityType.PIG, test.relativeVec(deck.toWorld(Vec3.atBottomCenterOf(cell[0]))).add(0, 0.2, 0));
				pigs[1] = test.spawnWithNoFreeWill(EntityType.PIG, test.relativeVec(deck.toWorld(Vec3.upFromBottomCenterOf(cell[1], 0.9))));
			} else if (t == 40) {
				check(test, pigs[0].getRemainingFireTicks() > 0, "свинья в огне не горит");
				check(test, pigs[1].getRemainingFireTicks() <= 0, "свинья в паутине горит");
				double height = deck.toYard(pigs[1].position()).y - cell[1].getY();
				check(test, height > 0.6, "паутина не держит: высота %.3f", height);
				pigs[0].discard();
				pigs[1].discard();
				test.succeed();
			}
		});
	}

	/** Воронка подбирает предмет, упавший на неё с воздуха. */
	@GameTest(maxTicks = 120)
	public void a_hopper_takes_what_falls_on_it(GameTestHelper test) {
		fill(test, 1, 3, 1, 5, 3, 5, Blocks.OAK_PLANKS);
		test.setBlock(3, 4, 3, Blocks.HOPPER);
		ServerConstruct deck = assemble(test, 1, 3, 1, 5, 4, 5);
		BlockPos[] hopper = {null};
		voyage(test, deck, t -> {
			if (t == 1) {
				hopper[0] = inYard(test, deck, 3, 4, 3);
			} else if (t == 30) {
				ItemEntity item = test.spawnItem(Items.EMERALD, test.relativeVec(deck.toWorld(Vec3.upFromBottomCenterOf(hopper[0], 1.5))));
				item.setDeltaMovement(Vec3.ZERO);
			} else if (t == 60) {
				var there = (BaseContainerBlockEntity) test.getLevel().getBlockEntity(hopper[0]);
				check(test, there.getItem(0).is(Items.EMERALD), "в воронке %s, на палубе %s", there.getItem(0), items(deck, Items.EMERALD));
				test.succeed();
			}
		});
	}

	/** Раздатчик на повёрнутой палубе стреляет туда, куда смотрит, и стрела летит уже в мире. */
	@GameTest(maxTicks = 100)
	public void a_dispenser_shoots_where_it_looks(GameTestHelper test) {
		fill(test, 1, 3, 1, 5, 3, 5, Blocks.OAK_PLANKS);
		test.setBlock(5, 4, 3, Blocks.DISPENSER.defaultBlockState().setValue(DispenserBlock.FACING, Direction.EAST));
		test.getBlockEntity(new BlockPos(5, 4, 3), BaseContainerBlockEntity.class).setItem(0, new ItemStack(Items.ARROW, 3));
		ServerConstruct deck = assemble(test, 1, 3, 1, 5, 4, 5);
		BlockPos[] dispenser = {null};
		voyage(test, deck, t -> {
			if (t == 1) {
				dispenser[0] = inYard(test, deck, 5, 4, 3);
			} else if (t == 40) {
				ServerLevel level = test.getLevel();
				level.getBlockState(dispenser[0]).tick(level, dispenser[0], level.random);
				List<Arrow> arrows = level.getEntitiesOfClass(Arrow.class, deck.bounds().inflate(2));
				check(test, arrows.size() == 1, "стрел в мире: %d", arrows.size());
				Vec3 front = deck.toWorld(Vec3.atCenterOf(dispenser[0]).add(0.7, 0, 0)), way = deck.frame().turnOut(new Vec3(1, 0, 0));
				Vec3 speed = arrows.getFirst().getDeltaMovement().subtract(deck.speed(front));
				near(test, "стрела у раздатчика", 0, arrows.getFirst().position().distanceTo(front), 0.5);
				check(test, speed.length() > 0.8 && speed.normalize().dot(way) > 0.95, "стрела летит %s, а раздатчик смотрит %s", speed, way);
				arrows.getFirst().discard();
				test.succeed();
			}
		});
	}

	/** Взрыв рядом ломает блоки конструкции по их прочности, как и блоки мира, и осколки падают в мир. */
	@GameTest(maxTicks = 100)
	public void an_explosion_breaks_a_construct(GameTestHelper test) {
		fill(test, 1, 3, 1, 3, 3, 5, Blocks.DIRT);
		fill(test, 4, 3, 1, 5, 3, 5, Blocks.OBSIDIAN);
		ServerConstruct deck = assemble(test, 1, 3, 1, 5, 3, 5);
		voyage(test, deck, t -> {
			if (t == 30) {
				Vec3 at = deck.toWorld(deck.box().move(deck.zero).getCenter().add(0, 1.2, 0));
				test.getLevel().explode(null, at.x, at.y, at.z, 2, Level.ExplosionInteraction.BLOCK);
				check(test, count(deck, Blocks.DIRT) < 12, "земли на палубе осталось %d из 15", count(deck, Blocks.DIRT));
				check(test, count(deck, Blocks.OBSIDIAN) == 10, "обсидиана осталось %d из 10", count(deck, Blocks.OBSIDIAN));
			} else if (t == 33) {
				check(test, !items(deck, Items.DIRT).isEmpty(), "осколки не выпали");
				items(deck, Items.DIRT).forEach(Entity::discard);
				test.succeed();
			}
		});
	}

	/** Спящий лежит в кровати на лету, встаёт рядом с ней, а после гибели возрождается там же. */
	@GameTest(environment = "dragonfly-test:night", maxTicks = 160)
	public void a_bed_aboard_is_home(GameTestHelper test) {
		fill(test, 1, 3, 1, 5, 3, 5, Blocks.OAK_PLANKS);
		BlockState bed = Blocks.WHITE_BED.defaultBlockState().setValue(net.minecraft.world.level.block.BedBlock.FACING, Direction.EAST);
		test.setBlock(new BlockPos(2, 4, 3), bed);
		test.setBlock(new BlockPos(3, 4, 3), bed.setValue(net.minecraft.world.level.block.BedBlock.PART, net.minecraft.world.level.block.state.properties.BedPart.HEAD));
		ServerConstruct deck = assemble(test, 1, 3, 1, 5, 4, 5);
		ServerPlayer[] player = {null};
		BlockPos[] head = {null};
		voyage(test, deck, t -> {
			if (t == 1) {
				head[0] = inYard(test, deck, 3, 4, 3);
				player[0] = guest(test, GameType.SURVIVAL);
				put(player[0], test.absoluteVec(new Vec3(3.5, 4, 1.8)));
			} else {
				player[0].connection.tick();
			}
			Vec3 pillow = t < 2 ? null : deck.toWorld(Vec3.upFromBottomCenterOf(head[0], 0.6875));
			if (t == 30) {
				try (Visit visit = Visit.reach(player[0], head[0])) {
					player[0].startSleeping(head[0]);
				}
				near(test, "лёг в кровать", 0, Figure.sole(deck, player[0]).distanceTo(Vec3.upFromBottomCenterOf(head[0], 0.6875)), 0.01);
			} else if (t == 60) {
				check(test, player[0].isSleeping(), "проснулся сам");
				near(test, "спит на лету", 0, Figure.sole(deck, player[0]).distanceTo(Vec3.upFromBottomCenterOf(head[0], 0.6875)), 0.01);
				player[0].stopSleepInBed(true, true);
				Shipyard.accept(player[0]);
				Vec3 at = deck.toYard(player[0].position());
				check(test, !player[0].isSleeping() && deck.box().move(deck.zero).inflate(0.5).contains(at), "встал не на палубе: %s", at);
				check(test, at.distanceTo(Vec3.atCenterOf(head[0])) < 3, "встал далеко от кровати: %s", at);
				player[0].setRespawnPosition(new ServerPlayer.RespawnConfig(LevelData.RespawnData.of(test.getLevel().dimension(), head[0], 0, 0), false), false);
				TeleportTransition home = player[0].findRespawnPositionAndUseSpawnBlock(true, TeleportTransition.DO_NOTHING);
				check(test, !home.missingRespawnBlock() && home.position().distanceTo(pillow) < 4, "возродится в %s, а кровать в %s", home.position(), pillow);
				leave(player[0]);
				test.succeed();
			}
		});
	}

	/** Поршень на летящей палубе толкает стоящего рядом. */
	@GameTest(maxTicks = 100)
	public void a_piston_pushes_on_a_deck(GameTestHelper test) {
		fill(test, 0, 3, 1, 5, 3, 5, Blocks.STONE);
		test.setBlock(1, 4, 3, Blocks.PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING, Direction.EAST));
		ServerConstruct deck = assemble(test, 0, 3, 1, 5, 4, 5);
		Entity[] pig = {null};
		BlockPos[] piston = {null};
		Vec3[] was = {null};
		voyage(test, deck, t -> {
			if (t == 1) {
				piston[0] = inYard(test, deck, 1, 4, 3);
			} else if (t == 20) {
				pig[0] = test.spawnWithNoFreeWill(EntityType.PIG, test.relativeVec(deck.toWorld(Vec3.atBottomCenterOf(piston[0]).add(1, 0.05, 0))));
			} else if (t == 40) {
				was[0] = Figure.sole(deck, pig[0]);
				test.getLevel().setBlockAndUpdate(piston[0].west(), Blocks.REDSTONE_BLOCK.defaultBlockState());
			} else if (t == 50) {
				check(test, test.getLevel().getBlockState(piston[0].east()).is(Blocks.PISTON_HEAD), "поршень не выдвинулся");
				Vec3 now = Figure.sole(deck, pig[0]);
				near(test, "свинья у самой головки поршня", 2, Figure.of(deck, pig[0]).minX - piston[0].getX(), 0.05);
				near(test, "поршень не сдвинул поперёк", 0, now.z - was[0].z, 0.1);
				near(test, "и не поднял", was[0].y, now.y, 0.1);
				pig[0].discard();
				test.succeed();
			}
		});
	}

	/** Из лодки на палубе выходят на палубу. */
	@GameTest(maxTicks = 100)
	public void a_rider_steps_out_onto_the_deck(GameTestHelper test) {
		fill(test, 0, 3, 0, 6, 3, 6, Blocks.STONE);
		ServerConstruct deck = assemble(test, 0, 3, 0, 6, 3, 6);
		Entity[] both = {null, null};
		voyage(test, deck, t -> {
			if (t == 2) {
				both[0] = test.spawn(EntityType.OAK_BOAT, new Vec3(3.5, 4.05, 3.5));
				both[1] = test.spawnWithNoFreeWill(EntityType.PIG, new Vec3(3.5, 4.6, 3.5));
				both[1].startRiding(both[0]);
			} else if (t == 40) {
				check(test, both[1].getVehicle() == both[0], "свинья не в лодке");
				both[1].stopRiding();
				Vec3 at = deck.toYard(both[1].position()), boat = deck.toYard(both[0].position());
				check(test, Math.hypot(at.x - boat.x, at.z - boat.z) > 0.5 && at.distanceTo(boat) < 3, "свинья в %s, лодка в %s", at, boat);
			} else if (t == 50) {
				check(test, Ride.of(both[1]).onConstruct(), "свинья не на палубе: %s", deck.toYard(both[1].position()));
				both[0].discard();
				both[1].discard();
				test.succeed();
			}
		});
	}
}
