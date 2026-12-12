package kinoko.server.node;

import io.netty.channel.Channel;
import kinoko.database.DatabaseManager;
import kinoko.packet.ClientPacket;
import kinoko.server.netty.NettyClient;
import kinoko.world.user.Account;
import kinoko.world.user.User;

public final class Client extends NettyClient {
    private boolean closed;
    private final boolean automated;
    private final boolean transientActor;
    private Account account;
    private User user;
    private byte[] machineId;
    private byte[] clientKey;

    public Client(ServerNode serverNode, Channel socketChannel) {
        this(serverNode, socketChannel, false);
    }

    public Client(ServerNode serverNode, Channel channel, boolean automated) {
        this(serverNode, channel, automated, false);
    }

    public Client(ServerNode serverNode, Channel channel, boolean automated, boolean transientActor) {
        super(serverNode, channel);
        if (transientActor && !automated) throw new IllegalArgumentException("Transient actors must be automated");
        this.automated = automated;
        this.transientActor = transientActor;
    }

    public boolean isTransientActor() { return transientActor; }

    public boolean isAutomated() { return automated; }

    public Account getAccount() {
        return account;
    }

    public void setAccount(Account account) {
        this.account = account;
    }

    public User getUser() {
        return user;
    }

    public void setUser(User user) {
        this.user = user;
    }

    public byte[] getMachineId() {
        return machineId;
    }

    public void setMachineId(byte[] machineId) {
        this.machineId = machineId;
    }

    public byte[] getClientKey() {
        return clientKey;
    }

    public void setClientKey(byte[] clientKey) {
        this.clientKey = clientKey;
    }

    public void sendPing() {
        write(ClientPacket.aliveReq());
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        if (user != null && !automated && !user.isInTransfer()) { kinoko.bot.KpqCrewService.dismiss(user); kinoko.bot.LpqCrewService.dismiss(user); kinoko.bot.TowerCrewService.ORBIS.dismiss(user); }
        super.close();
        if (transientActor) return;
        if (user == null) {
            if (account != null) {
                DatabaseManager.accountAccessor().saveAccount(account);
            }
        } else if (!user.isInTransfer()) {
            try {
                user.logout(true);
            } catch (Exception e) {
                e.printStackTrace();
            }
            DatabaseManager.accountAccessor().saveAccount(account);
            DatabaseManager.characterAccessor().saveCharacter(user.getCharacterData());
        }
        getServerNode().removeClient(this);
        account = null;
        user = null;
    }
}
