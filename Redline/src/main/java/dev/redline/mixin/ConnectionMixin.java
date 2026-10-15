package dev.redline.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.redline.Redline;
import dev.redline.event.events.PacketEvent;
import dev.redline.packet.PacketSafety;
import dev.redline.util.PacketUtil;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ServerboundClientTickEndPacket;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Packet hooks. {@code Connection} is shared with the integrated server, so every hook first checks
 * that this is the client's connection (it <em>receives</em> clientbound packets).
 * <p>
 * {@code @WrapMethod} (MixinExtras) is used instead of {@code @Inject}+cancel so other mods
 * wrapping the same methods (e.g. Fabric API networking) chain cleanly.
 */
@Mixin(Connection.class)
public abstract class ConnectionMixin {
	@Shadow
	public abstract PacketFlow getReceiving();

	/** Every public {@code send} overload funnels into this one. */
	@WrapMethod(method = "send(Lnet/minecraft/network/protocol/Packet;Lio/netty/channel/ChannelFutureListener;Z)V")
	private void redline$send(Packet<?> packet, @Nullable ChannelFutureListener listener, boolean flush, Operation<Void> original) {
		if (getReceiving() != PacketFlow.CLIENTBOUND || PacketUtil.isSilent()) {
			original.call(packet, listener, flush);
			return;
		}

		PacketEvent.Send event = Redline.EVENTS.post(new PacketEvent.Send(packet));
		if (!event.isCancelled()) {
			original.call(event.packet(), listener, flush);
		}
	}

	@Shadow
	private void sendPacket(Packet<?> packet, @Nullable ChannelFutureListener listener, boolean flush) {
		throw new AssertionError("shadowed");
	}

	/**
	 * The final packet handed to Netty, including queued and silent sends. Enforces the server's
	 * movement rules first (see {@link PacketSafety}), then reports what actually goes out.
	 */
	@Inject(method = "sendPacket", at = @At("HEAD"), cancellable = true)
	private void redline$sent(Packet<?> packet, @Nullable ChannelFutureListener listener, boolean flush, CallbackInfo ci) {
		if (getReceiving() != PacketFlow.CLIENTBOUND) {
			return;
		}
		switch (PacketSafety.check(packet)) {
			case Drop -> {
				ci.cancel();
				return;
			}
			case SplitThenSend -> {
				// Re-enters this method for the tick end (resets the flag, gets logged as Sent).
				sendPacket(ServerboundClientTickEndPacket.INSTANCE, null, false);
				PacketSafety.markPositionSent();
			}
			case Send -> {
			}
		}
		Redline.EVENTS.post(new PacketEvent.Sent(packet));
	}

	/** Runs on the network thread, before vanilla dispatches the packet to its handler. */
	@WrapMethod(method = "channelRead0(Lio/netty/channel/ChannelHandlerContext;Lnet/minecraft/network/protocol/Packet;)V")
	private void redline$receive(ChannelHandlerContext ctx, Packet<?> packet, Operation<Void> original) {
		if (getReceiving() != PacketFlow.CLIENTBOUND) {
			original.call(ctx, packet);
			return;
		}

		PacketEvent.Receive event = Redline.EVENTS.post(new PacketEvent.Receive(packet));
		if (!event.isCancelled()) {
			original.call(ctx, packet);
		}
	}
}
