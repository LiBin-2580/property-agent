package com.propertyagent.server.knowledge.application;

/** 子进程恢复测试夹具：保持 JVM 存活，等待专用恢复器按完整标识终止。 */
public final class DocumentImportRecoverySleeper {

    private DocumentImportRecoverySleeper() { }

    public static void main(String[] args) throws InterruptedException {
        try {
            int markerIndex = -1;
            for (int i = 0; i < args.length; i++) {
                if (DocumentImportParserProcess.CHILD_MARKER.equals(args[i])) markerIndex = i;
            }
            long startedAt = ProcessHandle.current().info().startInstant().orElseThrow().toEpochMilli();
            java.nio.file.Path directory = java.nio.file.Path.of(args[markerIndex + 4]);
            DocumentImportProcessIdentity.writeParserIdentity(directory, ProcessHandle.current().pid(),
                    startedAt, args[markerIndex + 1]);
        } catch (Exception failure) {
            System.exit(2);
        }
        Thread.sleep(java.time.Duration.ofHours(1).toMillis());
    }
}
