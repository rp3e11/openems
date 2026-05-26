package io.openems.edge.fronius.charger;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import io.openems.common.exceptions.OpenemsException;
import io.openems.edge.common.test.ComponentTest;
import io.openems.edge.fronius.ess.FroniusEssImpl;

public class FroniusEssDcChargerImplTest {

	private static class SpyFroniusEss extends FroniusEssImpl {

		private int addCalls;
		private int removeCalls;
		private boolean failOnAdd;

		private SpyFroniusEss() throws OpenemsException {
			super();
		}

		@Override
		public void addCharger(io.openems.edge.ess.dccharger.api.EssDcCharger charger) {
			if (this.failOnAdd) {
				throw new IllegalStateException("second charger not allowed");
			}
			this.addCalls++;
		}

		@Override
		public void removeCharger(io.openems.edge.ess.dccharger.api.EssDcCharger charger) {
			this.removeCalls++;
		}
	}

	@Test
	public void testDisabledChargerDoesNotRegisterOnEss() throws Exception {
		var ess = new SpyFroniusEss();
		var charger = new FroniusEssDcChargerImpl();

		new ComponentTest(charger) //
				.addReference("ess", ess) //
				.activate(MyConfig.create() //
						.setId("charger0") //
						.setEssId("ess0") //
						.setEnabled(false) //
						.build()) //
				.deactivate();

		assertEquals(0, ess.addCalls);
		assertEquals(0, ess.removeCalls);
	}

	@Test
	public void testEnabledChargerRegistersAndUnregistersOnEss() throws Exception {
		var ess = new SpyFroniusEss();
		var charger = new FroniusEssDcChargerImpl();

		new ComponentTest(charger) //
				.addReference("ess", ess) //
				.activate(MyConfig.create() //
						.setId("charger0") //
						.setEssId("ess0") //
						.setEnabled(true) //
						.build()) //
				.deactivate();

		assertEquals(1, ess.addCalls);
		assertEquals(1, ess.removeCalls);
	}

	@Test
	public void testDuplicateChargerMisconfigurationDoesNotFailActivation() throws Exception {
		var ess = new SpyFroniusEss();
		ess.failOnAdd = true;
		var charger = new FroniusEssDcChargerImpl();

		new ComponentTest(charger) //
				.addReference("ess", ess) //
				.activate(MyConfig.create() //
						.setId("charger0") //
						.setEssId("ess0") //
						.setEnabled(true) //
						.build()) //
				.deactivate();

		assertEquals(0, ess.addCalls);
		assertEquals(0, ess.removeCalls);
	}
}