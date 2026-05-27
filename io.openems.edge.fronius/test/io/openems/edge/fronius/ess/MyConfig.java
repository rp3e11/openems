package io.openems.edge.fronius.ess;

import io.openems.common.test.AbstractComponentConfig;

@SuppressWarnings("all")
public class MyConfig extends AbstractComponentConfig implements Config {

	protected static class Builder {
		private String id = null;
		private boolean readOnly;
		private String modbusId = null;
		private int modbusUnitId;
		private int capacity;
		private boolean chargeFromGrid;
		private int powerRateRevertTimeoutSeconds;
		private int zeroCrossingHoldThresholdWatts = 10;
		private int zeroCrossingHoldMaxCycles = 20;

		private Builder() {
		}

		public Builder setId(String id) {
			this.id = id;
			return this;
		}

		public Builder setReadOnly(boolean readOnly) {
			this.readOnly = readOnly;
			return this;
		}

		public Builder setModbusId(String modbusId) {
			this.modbusId = modbusId;
			return this;
		}

		public Builder setModbusUnitId(int modbusUnitId) {
			this.modbusUnitId = modbusUnitId;
			return this;
		}

		public Builder setCapacity(int capacity) {
			this.capacity = capacity;
			return this;
		}

		public Builder setChargeFromGrid(boolean chargeFromGrid) {
			this.chargeFromGrid = chargeFromGrid;
			return this;
		}

		public Builder setPowerRateRevertTimeoutSeconds(int powerRateRevertTimeoutSeconds) {
			this.powerRateRevertTimeoutSeconds = powerRateRevertTimeoutSeconds;
			return this;
		}

		public Builder setZeroCrossingHoldThresholdWatts(int zeroCrossingHoldThresholdWatts) {
			this.zeroCrossingHoldThresholdWatts = zeroCrossingHoldThresholdWatts;
			return this;
		}

		public Builder setZeroCrossingHoldMaxCycles(int zeroCrossingHoldMaxCycles) {
			this.zeroCrossingHoldMaxCycles = zeroCrossingHoldMaxCycles;
			return this;
		}

		public MyConfig build() {
			return new MyConfig(this);
		}
	}

	/**
	 * Creates a builder for a {@link MyConfig} instance.
	 *
	 * @return a new builder
	 */
	public static Builder create() {
		return new Builder();
	}

	private final Builder builder;

	private MyConfig(Builder builder) {
		super(Config.class, builder.id);
		this.builder = builder;
	}

	@Override
	public boolean readOnly() {
		return this.builder.readOnly;
	}

	@Override
	public String modbus_id() {
		return this.builder.modbusId;
	}

	@Override
	public int modbusUnitId() {
		return this.builder.modbusUnitId;
	}

	@Override
	public int capacity() {
		return this.builder.capacity;
	}

	@Override
	public boolean chargeFromGrid() {
		return this.builder.chargeFromGrid;
	}

	@Override
	public int powerRateRevertTimeoutSeconds() {
		return this.builder.powerRateRevertTimeoutSeconds;
	}

	@Override
	public int zeroCrossingHoldThresholdWatts() {
		return this.builder.zeroCrossingHoldThresholdWatts;
	}

	@Override
	public int zeroCrossingHoldMaxCycles() {
		return this.builder.zeroCrossingHoldMaxCycles;
	}
}