package io.openems.edge.fronius.charger;

import io.openems.edge.common.channel.Doc;
import io.openems.edge.common.component.OpenemsComponent;
import io.openems.edge.ess.dccharger.api.EssDcCharger;

/**
 * Represents the PV/MPPT (DC charger) side of a Fronius GEN24 hybrid inverter.
 *
 * <p>
 * The component carries no Modbus connection of its own: the
 * {@link io.openems.edge.fronius.ess.FroniusEss} owns the Modbus link, reads the
 * PV string power from SunSpec model 160 (modules 1 &amp; 2) and pushes it into
 * this charger's {@link EssDcCharger.ChannelId#ACTUAL_POWER}. Existing as a
 * separate {@link EssDcCharger} lets OpenEMS' Sum account the PV production as DC
 * production without double-counting the battery (which is already inside the
 * inverter's AC active power).
 */
public interface FroniusEssDcCharger extends EssDcCharger, OpenemsComponent {

	public enum ChannelId implements io.openems.edge.common.channel.ChannelId {
		;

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
