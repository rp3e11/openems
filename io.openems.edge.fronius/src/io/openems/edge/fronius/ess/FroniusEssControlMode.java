package io.openems.edge.fronius.ess;

import io.openems.common.types.OptionsEnum;

public enum FroniusEssControlMode implements OptionsEnum {
	UNDEFINED(-1, "Undefined"), //
	FOLLOW_SETPOINT(0, "Follow Setpoint"), //
	ZERO_CROSSING_HOLD(1, "Zero Crossing Hold");

	private final int value;
	private final String name;

	private FroniusEssControlMode(int value, String name) {
		this.value = value;
		this.name = name;
	}

	@Override
	public int getValue() {
		return this.value;
	}

	@Override
	public String getName() {
		return this.name;
	}

	@Override
	public OptionsEnum getUndefined() {
		return UNDEFINED;
	}
}