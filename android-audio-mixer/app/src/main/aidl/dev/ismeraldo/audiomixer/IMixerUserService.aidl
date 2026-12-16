package dev.ismeraldo.audiomixer;

interface IMixerUserService {
    void destroy() = 16777114;

    String probe() = 0;

    String applyRoutes(
            in String[] packages,
            in int[] deviceTypes,
            in String[] deviceAddresses,
            in int[] deviceIds) = 1;

    String playbackSnapshot() = 2;
}
