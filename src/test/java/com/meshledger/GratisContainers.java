package com.meshledger;

import org.testcontainers.containers.GenericContainer;
import org.testcontainers.images.builder.ImageFromDockerfile;

/**
 * Gratis for the tests that need it (the risk counters use its WINCR and sets, which Redis lacks). Gratis isn't
 * published as an image, so it is built from its public source at a pinned commit: the same base images as
 * Gratis's bench/Dockerfile. Set {@code -Dgratis.image=gratis:<sha>} to use an image built by bench/build-image.sh.
 */
public final class GratisContainers {

    /** Gratis master with sets (#70), GET's WRONGTYPE (#71), TCP_NODELAY (#72), BF.SCANDUMP/LOADCHUNK (#73), BF.INFO (#74) and SUNION (#75). */
    public static final String COMMIT = "73922c06ddfd8b81b20462c09301e03641d7c925";

    private GratisContainers() {
    }

    @SuppressWarnings("resource") // stopped by Testcontainers at the end of the run
    public static GenericContainer<?> gratis() {
        String image = System.getProperty("gratis.image");
        if (image != null && !image.isBlank()) return new GenericContainer<>(image).withExposedPorts(6379);
        String dockerfile = String.join("\n",
                "FROM eclipse-temurin:25-jdk@sha256:83f4a7fc27df94dcc7b8de04d14cbbba8da14406f921e966969c3b09000aa507 AS build",
                "ADD https://github.com/Abhishek6122008/Gratis/archive/" + COMMIT + ".tar.gz /gratis.tar.gz",
                "RUN mkdir /src /classes && tar -xzf /gratis.tar.gz -C /src --strip-components=1"
                        + " && javac -d /classes $(find /src/src/main/java -name '*.java')",
                "FROM eclipse-temurin:25-jre@sha256:ecdc0adb37bde1a281c4d245a3cd535004b1fc8322d560f5b09463b248c81df0",
                "COPY --from=build /classes /app",
                "EXPOSE 6379",
                "ENTRYPOINT [\"java\", \"-Xmx256m\", \"-cp\", \"/app\", \"Main\", \"--port\", \"6379\"]");
        return new GenericContainer<>(new ImageFromDockerfile("meshledger-test-gratis:" + COMMIT.substring(0, 7), false)
                .withFileFromString("Dockerfile", dockerfile))
                .withExposedPorts(6379);
    }

    public static String url(GenericContainer<?> gratis) {
        return "redis://" + gratis.getHost() + ":" + gratis.getMappedPort(6379);
    }
}
