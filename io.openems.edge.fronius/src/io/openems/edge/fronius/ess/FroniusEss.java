package io.openems.edge.fronius.ess;

import io.openems.common.channel.Level;
import io.openems.common.channel.Unit;
import io.openems.common.types.OpenemsType;
import io.openems.edge.bridge.modbus.api.ModbusComponent;
import io.openems.edge.common.channel.Doc;
import io.openems.edge.common.component.OpenemsComponent;
import io.openems.edge.ess.api.HybridEss;
import io.openems.edge.ess.api.ManagedSymmetricEss;
import io.openems.edge.ess.api.SymmetricEss;
import io.openems.edge.ess.dccharger.api.EssDcCharger;

public interface FroniusEss extends HybridEss, ManagedSymmetricEss, SymmetricEss, ModbusComponent, OpenemsComponent {

	/**
	 * Registers the {@link EssDcCharger} that represents the PV/MPPT side of this
	 * hybrid inverter.
	 *
	 * <p>
	 * A GEN24 has multiple PV MPPT inputs, but OpenEMS aggregates them into one DC
	 * charger. Likewise, approved battery systems may scale with additional modules
	 * or towers, but the inverter exposes them as one logical battery path.
	 * The ESS pushes the measured PV production into the charger's
	 * {@link EssDcCharger.ChannelId#ACTUAL_POWER}.
	 *
	 * @param charger the charger
	 */
	public void addCharger(EssDcCharger charger);

	/**
	 * Unregisters an {@link EssDcCharger}.
	 *
	 * @param charger the charger
	 */
	public void removeCharger(EssDcCharger charger);

	public enum ChannelId implements io.openems.edge.common.channel.ChannelId {
		CONTROL_MODE(Doc.of(FroniusEssControlMode.values())), //
		SERIAL_NUMBER(Doc.of(OpenemsType.STRING)), //
		CHARGE_POWER(Doc.of(OpenemsType.INTEGER).unit(Unit.WATT)), //
		DISCHARGE_POWER(Doc.of(OpenemsType.INTEGER).unit(Unit.WATT)), //
		// PV (DC) production of the two MPPT strings, S160 modules 1 & 2. Summed and
		// pushed into the EssDcCharger as the inverter's DC production.
		PV1_POWER(Doc.of(OpenemsType.INTEGER).unit(Unit.WATT)), //
		PV2_POWER(Doc.of(OpenemsType.INTEGER).unit(Unit.WATT)), //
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