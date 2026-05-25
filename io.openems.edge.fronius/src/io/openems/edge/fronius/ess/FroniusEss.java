package io.openems.edge.fronius.ess;

import io.openems.common.channel.Level;
import io.openems.common.channel.Unit;
import io.openems.common.types.OpenemsType;
import io.openems.edge.bridge.modbus.api.ModbusComponent;
import io.openems.edge.common.channel.Doc;
import io.openems.edge.common.component.OpenemsComponent;
import io.openems.edge.ess.api.ManagedSymmetricEss;
import io.openems.edge.ess.api.SymmetricEss;

public interface FroniusEss extends ManagedSymmetricEss, SymmetricEss, ModbusComponent, OpenemsComponent {

	public enum ChannelId implements io.openems.edge.common.channel.ChannelId {
		CONTROL_MODE(Doc.of(FroniusEssControlMode.values())), //
		SERIAL_NUMBER(Doc.of(OpenemsType.STRING)), //
		CHARGE_POWER(Doc.of(OpenemsType.INTEGER).unit(Unit.WATT)), //
		DISCHARGE_POWER(Doc.of(OpenemsType.INTEGER).unit(Unit.WATT)), //
		REQUESTED_ACTIVE_POWER(Doc.of(OpenemsType.INTEGER).unit(Unit.WATT)), //
		MIN_RESERVE_PERCENT(Doc.of(OpenemsType.INTEGER).unit(Unit.PERCENT)), //
		BATTERY_DISCONNECTED(Doc.of(Level.WARNING) //
				.text("Battery is not connected to the inverter (S122.StorConn bit 0 is 0)")), //
		ZERO_CROSSING_HOLD_TIMED_OUT(Doc.of(Level.WARNING) //
				.text("Zero-crossing hold exceeded zeroCrossingHoldMaxCycles; gave up holding at 0 W"));

		private final Doc doc;

		private ChannelId(Doc doc) {
			this.doc = doc;
		}

		@Override
		public Doc doc() {
			return this.doc;
		}
	}
}