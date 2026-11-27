package com.example.marketing.common.test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.Container;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.utility.DockerImageName;

/**
 * RocketMQ 5 name server and broker in one container (same image as deploy/docker-compose.yml).
 *
 * <p>RocketMQ clients get the broker address from the name server, so the broker must advertise an address that
 * is reachable from the test JVM. The broker therefore listens on a free host port that is bound to the same
 * port inside the container, and advertises the Docker host address. The name server port is mapped normally.
 * The store lives on tmpfs with small commit-log files.
 */
public class RocketMqContainer extends GenericContainer<RocketMqContainer> {

    public static final DockerImageName IMAGE = DockerImageName.parse("apache/rocketmq:5.3.2");
    private static final int NAMESRV_PORT = 9876;
    private static final String CONF = "/home/rocketmq/broker-test.conf";

    private final int brokerPort;

    public RocketMqContainer() {
        super(IMAGE);
        this.brokerPort = freePort();
        withExposedPorts(NAMESRV_PORT);
        setPortBindings(List.of(brokerPort + ":" + brokerPort));
        withTmpFs(Map.of("/home/rocketmq/store", "rw,mode=1777"));
        withCopyToContainer(Transferable.of(brokerConf(advertisedHost(), brokerPort)), CONF);
        withCommand("sh", "-c",
                "JAVA_OPT_EXT='-Xms256m -Xmx256m' nohup sh mqnamesrv > /tmp/namesrv.log 2>&1 & "
                        + "JAVA_OPT_EXT='-Xms512m -Xmx512m' sh mqbroker -n localhost:" + NAMESRV_PORT
                        + " -c " + CONF);
        waitingFor(Wait.forLogMessage(".*boot success.*", 1).withStartupTimeout(Duration.ofMinutes(3)));
    }

    /**
     * Name server address for {@code rocketmq.name-server}.
     */
    public String getNameServer() {
        return getHost() + ":" + getMappedPort(NAMESRV_PORT);
    }

    /**
     * Creates a topic with its RocketMQ 5 message type ({@code NORMAL}, {@code TRANSACTION}, {@code DELAY}).
     */
    public void createTopic(String topic, String messageType) {
        // "boot success" can be logged before the broker has registered with the name server; retry until it has
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (true) {
            Container.ExecResult result = exec("sh mqadmin updateTopic -n localhost:" + NAMESRV_PORT
                    + " -c DefaultCluster -t " + topic + " -r 4 -w 4 -a +message.type=" + messageType);
            if (result.getExitCode() == 0 && result.getStdout().contains("success")) {
                return;
            }
            if (System.nanoTime() > deadline) {
                throw new IllegalStateException("Cannot create topic " + topic + ": " + result.getStdout()
                        + result.getStderr());
            }
            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
    }

    private Container.ExecResult exec(String command) {
        try {
            return execInContainer("sh", "-c", command);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static String brokerConf(String advertisedHost, int port) {
        return """
                brokerClusterName=DefaultCluster
                brokerName=broker-test
                brokerId=0
                brokerIP1=%s
                listenPort=%d
                autoCreateTopicEnable=false
                autoCreateSubscriptionGroup=true
                timerWheelEnable=true
                transactionTimeOut=6000
                transactionCheckInterval=5000
                flushDiskType=ASYNC_FLUSH
                mappedFileSizeCommitLog=67108864
                mappedFileSizeTimerLog=16777216
                diskMaxUsedSpaceRatio=95
                """.formatted(advertisedHost, port);
    }

    private static String advertisedHost() {
        String host = DockerClientFactory.instance().dockerHostIpAddress();
        // "localhost" may resolve to ::1 first; Docker Desktop forwards IPv4 loopback reliably
        return "localhost".equals(host) ? "127.0.0.1" : host;
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            socket.setReuseAddress(true);
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
