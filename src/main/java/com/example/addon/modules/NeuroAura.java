package meteordevelopment.meteorclient.systems.modules.combat;

import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Categories;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.entity.SortPriority;
import meteordevelopment.meteorclient.utils.entity.TargetUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.Hand;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Random;

public class NeuroAura extends Module {
    private static final int HISTORY_SIZE = 10;

    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Double> range = sgGeneral.add(new DoubleSetting.Builder()
        .name("range")
        .description("Maximum target acquisition and attack range.")
        .defaultValue(4.5)
        .min(1.0)
        .sliderMax(6.0)
        .build()
    );

    private final Setting<Double> predictionFactor = sgGeneral.add(new DoubleSetting.Builder()
        .name("prediction-factor")
        .description("How many ticks ahead to lead the aim point based on average velocity.")
        .defaultValue(1.5)
        .min(0.0)
        .sliderMax(5.0)
        .build()
    );

    private final Setting<Double> gaussianWobble = sgGeneral.add(new DoubleSetting.Builder()
        .name("gaussian-wobble")
        .description("Standard deviation (in degrees) of the random Gaussian offset applied to rotations.")
        .defaultValue(1.2)
        .min(0.0)
        .sliderMax(5.0)
        .build()
    );

    private final Setting<Integer> minDelay = sgGeneral.add(new IntSetting.Builder()
        .name("min-delay")
        .description("Minimum random delay in ticks before attacking.")
        .defaultValue(1)
        .min(1)
        .max(3)
        .sliderRange(1, 3)
        .build()
    );

    private final Setting<Integer> maxDelay = sgGeneral.add(new IntSetting.Builder()
        .name("max-delay")
        .description("Maximum random delay in ticks before attacking.")
        .defaultValue(3)
        .min(1)
        .max(3)
        .sliderRange(1, 3)
        .build()
    );

    private final Setting<Boolean> onlyPlayers = sgGeneral.add(new BoolSetting.Builder()
        .name("only-players")
        .description("Only target players.")
        .defaultValue(true)
        .build()
    );

    private final Deque<Vec3d> positionHistory = new ArrayDeque<>(HISTORY_SIZE);
    private final Random random = new Random();

    private Entity currentTarget;
    private int delayTicks;

    public NeuroAura() {
        super(Categories.Combat, "neuro-aura", "Simulates neural aim prediction using movement history and Gaussian wobble.");
    }

    @Override
    public void onDeactivate() {
        resetTargetState();
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.world == null || mc.interactionManager == null) return;

        Entity target = TargetUtils.get(this::isValidTarget, SortPriority.LowestDistance);
        if (target == null) {
            resetTargetState();
            return;
        }

        if (target != currentTarget) {
            resetTargetState();
            currentTarget = target;
            delayTicks = nextRandomDelay();
        }

        // 1. Track target's center position for the last 10 ticks
        Vec3d centerPos = target.getBoundingBox().getCenter();
        if (positionHistory.size() >= HISTORY_SIZE) {
            positionHistory.pollFirst();
        }
        positionHistory.addLast(centerPos);

        // 2. Calculate predicted aim point from average velocity across the history window
        Vec3d predictedPoint = computePredictedPoint(centerPos);

        // 3. Convert to rotations and apply Gaussian wobble
        double yaw = Rotations.getYaw(predictedPoint) + random.nextGaussian() * gaussianWobble.get();
        double pitch = Rotations.getPitch(predictedPoint) + random.nextGaussian() * gaussianWobble.get();
        pitch = MathHelper.clamp(pitch, -90.0, 90.0);

        // 4. Rotate and attack after the randomized 1-3 tick delay
        boolean canAttack = mc.player.getAttackCooldownProgress(0.5f) >= 1.0f;
        if (canAttack && delayTicks > 0) {
            delayTicks--;
            Rotations.rotate(yaw, pitch);
            return;
        }

        if (canAttack) {
            Rotations.rotate(yaw, pitch, () -> {
                if (mc.player == null || mc.interactionManager == null) return;
                mc.interactionManager.attackEntity(mc.player, target);
                mc.player.swingHand(Hand.MAIN_HAND);
                delayTicks = nextRandomDelay();
            });
        } else {
            Rotations.rotate(yaw, pitch);
        }
    }

    private Vec3d computePredictedPoint(Vec3d currentCenter) {
        if (positionHistory.size() < 2) {
            return currentCenter;
        }

        Vec3d oldest = positionHistory.peekFirst();
        Vec3d newest = positionHistory.peekLast();
        int intervals = positionHistory.size() - 1;

        // Average per-tick displacement over the recorded window
        Vec3d avgVelocity = newest.subtract(oldest).multiply(1.0 / intervals);
        return currentCenter.add(avgVelocity.multiply(predictionFactor.get()));
    }

    private int nextRandomDelay() {
        int min = Math.min(minDelay.get(), maxDelay.get());
        int max = Math.max(minDelay.get(), maxDelay.get());
        return min + random.nextInt(max - min + 1);
    }

    private boolean isValidTarget(Entity entity) {
        if (entity == mc.player || !entity.isAlive()) return false;
        if (!(entity instanceof LivingEntity)) return false;
        if (onlyPlayers.get() && !(entity instanceof PlayerEntity)) return false;
        return mc.player.distanceTo(entity) <= range.get();
    }

    private void resetTargetState() {
        positionHistory.clear();
        currentTarget = null;
        delayTicks = 0;
    }
}
