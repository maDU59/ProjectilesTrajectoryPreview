package fr.madu59.ptp;


import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import fr.madu59.ptp.HandshakeNetworking.HANDSHAKE_C2SPayload;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Mod(Ptp.MOD_ID)
public class Ptp {
	public static final String MOD_ID = "ptp";

	// This logger is used to write text to the console and the log file.
	// It is considered best practice to use your mod id as the logger's name.
	// That way, it's clear which mod wrote info, warnings, and errors.
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	public Ptp(IEventBus modEventBus, ModContainer modContainer) {
		// This code runs as soon as Minecraft is in a mod-load-ready state.
		// However, some things (like resources) may still be uninitialized.
		// Proceed with mild caution.

		modEventBus.addListener(Ptp::registerPayloads);
	}

	@SubscribeEvent
	public static void registerPayloads(final RegisterPayloadHandlersEvent event) {
		final PayloadRegistrar registrar = event.registrar("1").optional();

		registrar.playToServer(
				HANDSHAKE_C2SPayload.ID,
				HANDSHAKE_C2SPayload.CODEC,
				(payload, context) -> {}
		);
	}
}