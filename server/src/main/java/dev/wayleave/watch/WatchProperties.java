package dev.wayleave.watch;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param pollInterval how often a stream looks for new writes
 * @param positionInterval how often a stream without writes shows that it is alive and where it stands
 * @param maxStreams streams of one tenant on one instance
 */
@ConfigurationProperties("wayleave.watch")
record WatchProperties(Duration pollInterval, Duration positionInterval, int maxStreams) {}
