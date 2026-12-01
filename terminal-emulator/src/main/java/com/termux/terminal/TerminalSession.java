package com.termux.terminal;

import android.annotation.SuppressLint;
import android.os.Handler;
import android.os.Message;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;

import java.io.File;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * A terminal session, consisting of a process coupled to a terminal interface.
 * <p>
 * The subprocess will be executed by the constructor, and when the size is made known by a call to
 * {@link #updateSize(int, int)} terminal emulation will begin and threads will be spawned to handle the subprocess I/O.
 * All terminal emulation and callback methods will be performed on the main thread.
 * <p>
 * The child process may be exited forcefully by using the {@link #finishIfRunning()} method.
 * <p>
 * NOTE: The terminal session may outlive the EmulatorView, so be careful with callbacks!
 */
public final class TerminalSession extends TerminalOutput {

    private static final int MSG_NEW_INPUT = 1;
    private static final int MSG_PROCESS_EXITED = 4;

    public final String mHandle = UUID.randomUUID().toString();

    TerminalEmulator mEmulator;

    /**
     * A queue written to from a separate thread when the process outputs, and read by main thread to process by
     * terminal emulator.
     */
    // Buffer short PTY bursts while the main thread is parsing and drawing. Match Termux's
    // 64 KiB receive queue; the handler still limits each UI-thread parse turn separately.
    final ByteQueue mProcessToTerminalIOQueue = new ByteQueue(64 * 1024);
    /**
     * A queue written to from the main thread due to user interaction, and read by another thread which forwards by
     * writing to the {@link #mTerminalFileDescriptor}.
     */
    final ByteQueue mTerminalToProcessIOQueue = new ByteQueue(4096);
    /** Buffer to write translate code points into utf8 before writing to mTerminalToProcessIOQueue */
    private final byte[] mUtf8InputBuffer = new byte[5];

    /** Callback which gets notified when a session finishes or changes title. */
    TerminalSessionClient mClient;

    /** The pid of the shell process. 0 if not started and -1 if finished running. */
    int mShellPid;

    /** The exit status of the shell process. Only valid if ${@link #mShellPid} is -1. */
    int mShellExitStatus;

    /**
     * The file descriptor referencing the master half of a pseudo-terminal pair, resulting from calling
     * {@link JNI#createSubprocess(String, String, String[], String[], int[], int, int)}.
     */
    private int mTerminalFileDescriptor;

    /** Set by the application for user identification of session, not by terminal. */
    public String mSessionName;

    final Handler mMainThreadHandler = new MainThreadHandler();
    private static final long SYNCHRONIZED_UPDATE_TIMEOUT_MS = 1000;
    private boolean mSynchronizedUpdateTimeoutScheduled;
    private boolean mResizeRedrawPending;
    private final Runnable mSynchronizedUpdateTimeout = () -> {
        mSynchronizedUpdateTimeoutScheduled = false;
        boolean redraw = mResizeRedrawPending;
        if (mEmulator != null && mEmulator.isSynchronizedUpdateInProgress()) {
            mEmulator.endSynchronizedUpdate();
            redraw = true;
        }
        if (redraw) {
            mResizeRedrawPending = false;
            notifyScreenUpdate();
        }
    };

    private GraphicsTransfer mGraphicsTransfer;

    private final String mShellPath;
    private final String mCwd;
    private final String[] mArgs;
    private final String[] mEnv;
    private final Integer mTranscriptRows;
    private final boolean mShowProcessCompletionMessage;


    private static final String LOG_TAG = "TerminalSession";

    public TerminalSession(String shellPath, String cwd, String[] args, String[] env, Integer transcriptRows, TerminalSessionClient client) {
        this(shellPath, cwd, args, env, transcriptRows, client, true);
    }

    /**
     * Create a session with an optional legacy completion line in terminal scrollback.
     * Process status and {@link TerminalSessionClient#onSessionFinished(TerminalSession)} are
     * reported regardless of this display setting.
     */
    public TerminalSession(String shellPath, String cwd, String[] args, String[] env, Integer transcriptRows,
                           TerminalSessionClient client, boolean showProcessCompletionMessage) {
        this.mShellPath = shellPath;
        this.mCwd = cwd;
        this.mArgs = args;
        this.mEnv = env;
        this.mTranscriptRows = transcriptRows;
        this.mClient = client;
        this.mShowProcessCompletionMessage = showProcessCompletionMessage;
    }

    public void setGraphicsTransfer(GraphicsTransfer transfer) {
        mGraphicsTransfer = transfer;
    }

    @Override GraphicsTransfer graphicsTransfer() { return mGraphicsTransfer; }

    static String processCompletionMessage(boolean enabled, int exitCode) {
        if (!enabled) return null;

        String exitDescription = "\r\n[Process completed";
        if (exitCode > 0) {
            // Non-zero process exit.
            exitDescription += " (code " + exitCode + ")";
        } else if (exitCode < 0) {
            // Negated signal.
            exitDescription += " (signal " + (-exitCode) + ")";
        }
        return exitDescription + " - press Enter]";
    }

    /**
     * @param client The {@link TerminalSessionClient} interface implementation to allow
     *               for communication between {@link TerminalSession} and its client.
     */
    public void updateTerminalSessionClient(TerminalSessionClient client) {
        mClient = client;

        if (mEmulator != null)
            mEmulator.updateTerminalSessionClient(client);
    }

    /** Inform the attached pty of the new size and reflow or initialize the emulator. */
    public void updateSize(int columns, int rows) {
        updateSize(columns, rows, 0, 0);
    }

    public void updateSize(int columns, int rows, float cellWidth, int cellHeight) {
        if (mEmulator == null) {
            initializeEmulator(columns, rows, cellWidth, cellHeight);
        } else {
            boolean resizedGrid = mEmulator.mColumns != columns || mEmulator.mRows != rows;
            if (!resizedGrid && mEmulator.getCellWidth() == cellWidth && mEmulator.getCellHeight() == cellHeight) return;
            mEmulator.setCellSize(cellWidth, cellHeight);
            // A full-screen TUI has not redrawn its layout for the new grid yet.
            // Avoid exposing the emulator's reflowed copy of the old frame.
            if (resizedGrid && mEmulator.isAlternateBufferActive()) {
                mResizeRedrawPending = true;
                if (!mEmulator.isSynchronizedUpdateInProgress()) {
                    // Keep the last complete frame hidden until output arrives. If the
                    // application never responds to SIGWINCH, recover one second after
                    // the most recent resize instead of leaving the view blank forever.
                    mMainThreadHandler.removeCallbacks(mSynchronizedUpdateTimeout);
                    mSynchronizedUpdateTimeoutScheduled = false;
                    scheduleSynchronizedUpdateTimeout();
                }
            }
            setPtyWindowSize(columns, rows, cellWidth, cellHeight);
            mEmulator.resize(columns, rows);
        }
    }

    private void setPtyWindowSize(int columns, int rows, float cellWidth, int cellHeight) {
        if (cellWidth <= 0 || cellHeight <= 0 ||
            JNI.setPtyWindowSizeWithPixels(mTerminalFileDescriptor, rows, columns,
                Math.min(65535, Math.round(columns * cellWidth)), (int) Math.min(65535L, (long) rows * cellHeight)) != 0) {
            JNI.setPtyWindowSize(mTerminalFileDescriptor, rows, columns);
        }
    }

    public boolean isResizeRedrawPending() {
        return mResizeRedrawPending;
    }

    private void scheduleSynchronizedUpdateTimeout() {
        if (!mSynchronizedUpdateTimeoutScheduled) {
            mSynchronizedUpdateTimeoutScheduled = true;
            mMainThreadHandler.postDelayed(mSynchronizedUpdateTimeout, SYNCHRONIZED_UPDATE_TIMEOUT_MS);
        }
    }

    private void finishDeferredRedraw() {
        mResizeRedrawPending = false;
        mMainThreadHandler.removeCallbacks(mSynchronizedUpdateTimeout);
        mSynchronizedUpdateTimeoutScheduled = false;
    }

    /** The terminal title as set through escape sequences or null if none set. */
    public String getTitle() {
        return (mEmulator == null) ? null : mEmulator.getTitle();
    }

    /**
     * Set the terminal emulator's window size and start terminal emulation.
     *
     * @param columns The number of columns in the terminal window.
     * @param rows    The number of rows in the terminal window.
     */
    public void initializeEmulator(int columns, int rows) {
        initializeEmulator(columns, rows, 0, 0);
    }

    private void initializeEmulator(int columns, int rows, float cellWidth, int cellHeight) {
        mEmulator = new TerminalEmulator(this, columns, rows, mTranscriptRows, mClient);
        mEmulator.setCellSize(cellWidth, cellHeight);

        int[] processId = new int[1];
        mTerminalFileDescriptor = JNI.createSubprocess(mShellPath, mCwd, mArgs, mEnv, processId, rows, columns);
        mShellPid = processId[0];
        if (cellWidth > 0 && cellHeight > 0) setPtyWindowSize(columns, rows, cellWidth, cellHeight);

        final FileDescriptor terminalFileDescriptorWrapped = wrapFileDescriptor(mTerminalFileDescriptor, mClient);

        new Thread("TermSessionInputReader[pid=" + mShellPid + "]") {
            @Override
            public void run() {
                try (InputStream termIn = new FileInputStream(terminalFileDescriptorWrapped)) {
                    final byte[] buffer = new byte[4096];
                    while (true) {
                        int read = termIn.read(buffer);
                        if (read == -1) return;
                        TerminalTrace.instant("TTerm PTY read");
                        boolean trace = TerminalTrace.beginSection("TTerm PTY read enqueue");
                        try {
                            if (!mProcessToTerminalIOQueue.write(buffer, 0, read)) return;
                            // There may already be an input notification waiting on the main thread.
                            // Coalesce reads so a busy PTY cannot flood the UI queue with one redraw
                            // request per 4 KiB read.
                            if (!mMainThreadHandler.hasMessages(MSG_NEW_INPUT)) {
                                mMainThreadHandler.sendEmptyMessage(MSG_NEW_INPUT);
                            }
                        } finally {
                            TerminalTrace.endSection(trace);
                        }
                    }
                } catch (Exception e) {
                    // Ignore, just shutting down.
                }
            }
        }.start();

        new Thread("TermSessionOutputWriter[pid=" + mShellPid + "]") {
            @Override
            public void run() {
                final byte[] buffer = new byte[4096];
                try (FileOutputStream termOut = new FileOutputStream(terminalFileDescriptorWrapped)) {
                    while (true) {
                        int bytesToWrite = mTerminalToProcessIOQueue.read(buffer, true);
                        if (bytesToWrite == -1) return;
                        boolean trace = TerminalTrace.beginSection("TTerm PTY write");
                        try {
                            termOut.write(buffer, 0, bytesToWrite);
                        } finally {
                            TerminalTrace.endSection(trace);
                        }
                    }
                } catch (IOException e) {
                    // Ignore.
                }
            }
        }.start();

        new Thread("TermSessionWaiter[pid=" + mShellPid + "]") {
            @Override
            public void run() {
                int processExitCode = JNI.waitFor(mShellPid);
                mMainThreadHandler.sendMessage(mMainThreadHandler.obtainMessage(MSG_PROCESS_EXITED, processExitCode));
            }
        }.start();

    }

    /** Write data to the shell process. */
    @Override
    public void write(byte[] data, int offset, int count) {
        boolean trace = TerminalTrace.beginSection("TTerm input enqueue");
        try {
            if (mShellPid > 0) mTerminalToProcessIOQueue.write(data, offset, count);
        } finally {
            TerminalTrace.endSection(trace);
        }
    }

    /** Write the Unicode code point to the terminal encoded in UTF-8. */
    public void writeCodePoint(boolean prependEscape, int codePoint) {
        if (codePoint > 1114111 || (codePoint >= 0xD800 && codePoint <= 0xDFFF)) {
            // 1114111 (= 2**16 + 1024**2 - 1) is the highest code point, [0xD800,0xDFFF] is the surrogate range.
            throw new IllegalArgumentException("Invalid code point: " + codePoint);
        }

        int bufferPosition = 0;
        if (prependEscape) mUtf8InputBuffer[bufferPosition++] = 27;

        if (codePoint <= /* 7 bits */0b1111111) {
            mUtf8InputBuffer[bufferPosition++] = (byte) codePoint;
        } else if (codePoint <= /* 11 bits */0b11111111111) {
            /* 110xxxxx leading byte with leading 5 bits */
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b11000000 | (codePoint >> 6));
            /* 10xxxxxx continuation byte with following 6 bits */
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b10000000 | (codePoint & 0b111111));
        } else if (codePoint <= /* 16 bits */0b1111111111111111) {
            /* 1110xxxx leading byte with leading 4 bits */
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b11100000 | (codePoint >> 12));
            /* 10xxxxxx continuation byte with following 6 bits */
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b10000000 | ((codePoint >> 6) & 0b111111));
            /* 10xxxxxx continuation byte with following 6 bits */
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b10000000 | (codePoint & 0b111111));
        } else { /* We have checked codePoint <= 1114111 above, so we have max 21 bits = 0b111111111111111111111 */
            /* 11110xxx leading byte with leading 3 bits */
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b11110000 | (codePoint >> 18));
            /* 10xxxxxx continuation byte with following 6 bits */
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b10000000 | ((codePoint >> 12) & 0b111111));
            /* 10xxxxxx continuation byte with following 6 bits */
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b10000000 | ((codePoint >> 6) & 0b111111));
            /* 10xxxxxx continuation byte with following 6 bits */
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b10000000 | (codePoint & 0b111111));
        }
        write(mUtf8InputBuffer, 0, bufferPosition);
    }

    public TerminalEmulator getEmulator() {
        return mEmulator;
    }

    /** Notify the {@link #mClient} that the screen has changed. */
    protected void notifyScreenUpdate() {
        mClient.onTextChanged(this);
    }

    /** Reset state for terminal emulator state. */
    public void reset() {
        finishDeferredRedraw();
        mEmulator.reset();
        notifyScreenUpdate();
    }

    /** Finish this terminal session by sending SIGKILL to the shell. */
    public void finishIfRunning() {
        if (isRunning()) {
            try {
                Os.kill(mShellPid, OsConstants.SIGKILL);
            } catch (ErrnoException e) {
                mClient.logWarn(LOG_TAG, "Failed sending SIGKILL: " + e.getMessage());
            }
        }
    }

    /** Cleanup resources when the process exits. */
    void cleanupResources(int exitStatus) {
        synchronized (this) {
            mShellPid = -1;
            mShellExitStatus = exitStatus;
        }

        // Stop the reader and writer threads, and close the I/O streams
        mTerminalToProcessIOQueue.close();
        mProcessToTerminalIOQueue.close();
        JNI.close(mTerminalFileDescriptor);
    }

    @Override
    public void titleChanged(String oldTitle, String newTitle) {
        mClient.onTitleChanged(this);
    }

    public synchronized boolean isRunning() {
        return mShellPid != -1;
    }

    /** Only valid if not {@link #isRunning()}. */
    public synchronized int getExitStatus() {
        return mShellExitStatus;
    }

    @Override
    public void onCopyTextToClipboard(String text) {
        mClient.onCopyTextToClipboard(this, text);
    }

    @Override
    public void onPasteTextFromClipboard() {
        mClient.onPasteTextFromClipboard(this);
    }

    @Override
    public void onBell() {
        mClient.onBell(this);
    }

    @Override
    public void onColorsChanged() {
        mClient.onColorsChanged(this);
    }

    public int getPid() {
        return mShellPid;
    }

    /** Returns the shell's working directory or null if it was unavailable. */
    public String getCwd() {
        if (mShellPid < 1) {
            return null;
        }
        try {
            final String cwdSymlink = String.format("/proc/%s/cwd/", mShellPid);
            String outputPath = new File(cwdSymlink).getCanonicalPath();
            String outputPathWithTrailingSlash = outputPath;
            if (!outputPath.endsWith("/")) {
                outputPathWithTrailingSlash += '/';
            }
            if (!cwdSymlink.equals(outputPathWithTrailingSlash)) {
                return outputPath;
            }
        } catch (IOException | SecurityException e) {
            mClient.logStackTraceWithMessage(LOG_TAG, "Error getting current directory", e);
        }
        return null;
    }

    private static FileDescriptor wrapFileDescriptor(int fileDescriptor, TerminalSessionClient client) {
        FileDescriptor result = new FileDescriptor();
        try {
            Field descriptorField;
            try {
                descriptorField = FileDescriptor.class.getDeclaredField("descriptor");
            } catch (NoSuchFieldException e) {
                // For desktop java:
                descriptorField = FileDescriptor.class.getDeclaredField("fd");
            }
            descriptorField.setAccessible(true);
            descriptorField.set(result, fileDescriptor);
        } catch (NoSuchFieldException | IllegalAccessException | IllegalArgumentException e) {
            client.logStackTraceWithMessage(LOG_TAG, "Error accessing FileDescriptor#descriptor private field", e);
            System.exit(1);
        }
        return result;
    }

    @SuppressLint("HandlerLeak")
    class MainThreadHandler extends Handler {

        final byte[] mReceiveBuffer = new byte[4 * 1024];
        private static final int MAX_BYTES_PER_MESSAGE = 16 * 1024;

        @Override
        public void handleMessage(Message msg) {
            boolean trace = TerminalTrace.beginSection("TTerm PTY parse and update");
            try {
                int totalBytesRead = 0;
                int bytesRead;
                boolean processExited = msg.what == MSG_PROCESS_EXITED;
                int byteBudget = processExited ? Integer.MAX_VALUE : MAX_BYTES_PER_MESSAGE;
                while (totalBytesRead < byteBudget
                    && (bytesRead = mProcessToTerminalIOQueue.read(mReceiveBuffer, false)) > 0) {
                    mEmulator.append(mReceiveBuffer, bytesRead);
                    totalBytesRead += bytesRead;
                }

                if (totalBytesRead > 0) {
                    if (mEmulator.isSynchronizedUpdateInProgress()) {
                        scheduleSynchronizedUpdateTimeout();
                    } else {
                        finishDeferredRedraw();
                        notifyScreenUpdate();
                    }
                }

                // If the byte budget was exhausted, keep draining on a later main-thread turn so a
                // continuous stream cannot monopolize input and gesture handling.
                if (!processExited && totalBytesRead >= MAX_BYTES_PER_MESSAGE
                    && !mMainThreadHandler.hasMessages(MSG_NEW_INPUT)) {
                    mMainThreadHandler.sendEmptyMessage(MSG_NEW_INPUT);
                }

                if (processExited) {
                    int exitCode = (Integer) msg.obj;
                    cleanupResources(exitCode);

                    String exitDescription = processCompletionMessage(mShowProcessCompletionMessage, exitCode);
                    if (exitDescription != null) {
                        byte[] bytesToWrite = exitDescription.getBytes(StandardCharsets.UTF_8);
                        mEmulator.append(bytesToWrite, bytesToWrite.length);
                        notifyScreenUpdate();
                    }

                    mClient.onSessionFinished(TerminalSession.this);
                }
            } finally {
                TerminalTrace.endSection(trace);
            }
        }

    }

}
