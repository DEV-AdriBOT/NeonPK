package neon.dev.neonpk.core.agent;

import neon.dev.neonpk.core.plan.GeometricGuide;
import neon.dev.neonpk.core.plan.Guide;
import neon.dev.neonpk.core.plan.Primitive;
import neon.dev.neonpk.core.route.Vec3d;
import neon.dev.neonpk.core.sim.BlockGrid;
import neon.dev.neonpk.core.sim.PlayerState;

/**
 * The learned guide: it scales the geometric estimate and reorders the moves the search
 * tries first.
 *
 * <p>Both outputs are deliberately bounded. The heuristic can only be stretched or shrunk by
 * half, and a move's priority can only shift by a few ticks. A network that has learned
 * nothing useful therefore degrades to roughly the hand-written heuristic, and one that has
 * learned something harmful still cannot make the search accept a move the simulator
 * rejects — it can only waste time. Feasibility is never up for negotiation.
 */
public final class NnGuide implements Guide {

	/** Move families the policy head ranks. Individual yaw offsets are not distinguished. */
	public enum Category {
		SPRINT_JUMP,
		WALK_JUMP,
		STANDING_JUMP,
		SPRINT,
		WALK,
		SNEAK,
		COAST
	}

	private static final Category[] CATEGORIES = Category.values();
	public static final int OUTPUT_SIZE = 1 + CATEGORIES.length;

	/** The strongest the network may scale the geometric heuristic, either way. */
	private static final double HEURISTIC_RANGE = 0.5;
	/** The largest priority nudge, in ticks. */
	private static final double BIAS_RANGE = 4.0;

	private final Mlp network;
	private final BlockGrid grid;
	private final GeometricGuide geometric = new GeometricGuide();
	private final double[] features = new double[Features.SIZE];

	/** Outputs for the state {@link #bias} is currently being asked about, by identity. */
	private PlayerState cachedFor;
	private final double[] cachedOutputs = new double[OUTPUT_SIZE];

	public NnGuide(Mlp network, BlockGrid grid) {
		if (network.inputSize() != Features.SIZE || network.outputSize() != OUTPUT_SIZE) {
			throw new IllegalArgumentException("network shape does not match the features: expected "
				+ Features.SIZE + "->" + OUTPUT_SIZE
				+ " but got " + network.inputSize() + "->" + network.outputSize());
		}
		this.network = network;
		this.grid = grid;
	}

	/** A freshly initialised network of the right shape. */
	public static Mlp newNetwork(java.util.Random random) {
		Mlp mlp = new Mlp(Features.SIZE, 48, 24, OUTPUT_SIZE);
		mlp.randomise(random);
		return mlp;
	}

	public Mlp network() {
		return network;
	}

	@Override
	public double estimateTicks(PlayerState state, Vec3d goal) {
		double base = geometric.estimateTicks(state, goal);
		double[] outputs = evaluate(state, goal);
		double scale = 1.0 + HEURISTIC_RANGE * Math.tanh(outputs[0]);
		return base * scale;
	}

	@Override
	public double bias(PlayerState state, Vec3d goal, Primitive primitive) {
		double[] outputs = evaluate(state, goal);
		double raw = outputs[1 + categoryOf(primitive).ordinal()];
		return BIAS_RANGE * Math.tanh(raw) + geometric.bias(state, goal, primitive);
	}

	private double[] evaluate(PlayerState state, Vec3d goal) {
		if (state == cachedFor) {
			return cachedOutputs;
		}
		Features.extract(state, goal, grid, features);
		double[] outputs = network.forward(features);
		System.arraycopy(outputs, 0, cachedOutputs, 0, OUTPUT_SIZE);
		cachedFor = state;
		return cachedOutputs;
	}

	public static Category categoryOf(Primitive primitive) {
		if (primitive.isJump()) {
			if (primitive.usesSprint()) {
				return Category.SPRINT_JUMP;
			}
			return (primitive.keys() & Primitive.FORWARD) != 0
				|| (primitive.keys() & Primitive.BACKWARD) != 0
				? Category.WALK_JUMP
				: Category.STANDING_JUMP;
		}
		if (primitive.keys() == 0) {
			return Category.COAST;
		}
		if (primitive.usesSneak()) {
			return Category.SNEAK;
		}
		return primitive.usesSprint() ? Category.SPRINT : Category.WALK;
	}

	@Override
	public String describe() {
		return "network (" + network.parameterCount() + " weights)";
	}
}
