package in.picswipe.studio;

import static android.opengl.EGL14.*;
import static android.opengl.GLES20.*;

import android.graphics.SurfaceTexture;
import android.opengl.*;
import android.view.Surface;

import java.io.*;
import java.nio.*;

/** MediaCodec decoder -> external GL texture -> encoder input surface. */
final class Frames implements AutoCloseable {
    EGLDisplay display = EGL_NO_DISPLAY;
    EGLContext context = EGL_NO_CONTEXT;
    EGLSurface window = EGL_NO_SURFACE;
    Surface target, surface;
    SurfaceTexture tex;
    final Object frame = new Object();
    boolean available;
    int program;
    FloatBuffer vertices;
    float[] matrix = new float[16];

    static void require(boolean ok) throws IOException {
        if (!ok) throw new IOException("Surface unavailable");
    }

    static int shader(int type, String code) throws Exception {
        int id = glCreateShader(type);
        glShaderSource(id, code);
        glCompileShader(id);
        int[] val = new int[1];
        glGetShaderiv(id, GL_COMPILE_STATUS, val, 0);
        require(val[0] != 0);
        return id;
    }

    void open(Surface target, int width, int height) throws Exception {
        this.target = target;
        display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
        int[] count = new int[1];
        require(eglInitialize(display, null, 0, null, 0));
        EGLConfig[] config = new EGLConfig[1];
        require(
                eglChooseConfig(
                                display,
                                new int[] {
                                    EGL_RED_SIZE,
                                    8,
                                    EGL_GREEN_SIZE,
                                    8,
                                    EGL_BLUE_SIZE,
                                    8,
                                    EGL_RENDERABLE_TYPE,
                                    EGL_OPENGL_ES2_BIT,
                                    EGL_SURFACE_TYPE,
                                    EGL_WINDOW_BIT,
                                    0x3142,
                                    1,
                                    EGL_NONE
                                },
                                0,
                                config,
                                0,
                                1,
                                count,
                                0)
                        && count[0] > 0);
        context =
                eglCreateContext(
                        display,
                        config[0],
                        EGL_NO_CONTEXT,
                        new int[] {EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE},
                        0);
        window = eglCreateWindowSurface(display, config[0], target, new int[] {EGL_NONE}, 0);
        require(
                !EGL_NO_CONTEXT.equals(context)
                        && !EGL_NO_SURFACE.equals(window)
                        && eglMakeCurrent(display, window, window, context));
        program = glCreateProgram();
        int vs =
                shader(
                        GL_VERTEX_SHADER,
                        "attribute vec4 p; uniform mat4 t; varying vec2 uv; void"
                            + " main(){gl_Position=vec4(p.xy,0.,1.);uv=(t*vec4(p.zw,0.,1.)).xy;}");
        int fs =
                shader(
                        GL_FRAGMENT_SHADER,
                        "#extension GL_OES_EGL_image_external : require\n"
                            + "precision highp float; varying vec2 uv; uniform samplerExternalOES"
                            + " s; void main(){gl_FragColor=texture2D(s,uv);}");
        glAttachShader(program, vs);
        glAttachShader(program, fs);
        glLinkProgram(program);
        glGetProgramiv(program, GL_LINK_STATUS, count, 0);
        require(count[0] != 0);
        glDeleteShader(vs);
        glDeleteShader(fs);
        glUseProgram(program);
        vertices = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        vertices.put(new float[] {-1, -1, 0, 0, 1, -1, 1, 0, -1, 1, 0, 1, 1, 1, 1, 1}).position(0);
        int loc = glGetAttribLocation(program, "p");
        glEnableVertexAttribArray(loc);
        glVertexAttribPointer(loc, 4, GL_FLOAT, false, 16, vertices);
        glViewport(0, 0, width, height);
        glGenTextures(1, count, 0);
        int ext = GLES11Ext.GL_TEXTURE_EXTERNAL_OES;
        glBindTexture(ext, count[0]);
        glTexParameteri(ext, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(ext, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(ext, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(ext, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        require(glGetError() == GL_NO_ERROR);
        tex = new SurfaceTexture(count[0]);
        tex.setDefaultBufferSize(width, height);
        tex.setOnFrameAvailableListener(
                st -> {
                    synchronized (frame) {
                        available = true;
                        frame.notifyAll();
                    }
                });
        surface = new Surface(tex);
    }

    void render(long pts) throws Exception {
        synchronized (frame) {
            long until = android.os.SystemClock.elapsedRealtime() + 30000;
            while (!available) {
                frame.wait(500);
                if (android.os.SystemClock.elapsedRealtime() > until)
                    throw new IOException("Frame timeout");
            }
            available = false;
        }
        tex.updateTexImage();
        tex.getTransformMatrix(matrix);
        glUniformMatrix4fv(glGetUniformLocation(program, "t"), 1, false, matrix, 0);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
        require(glGetError() == GL_NO_ERROR);
        require(EGLExt.eglPresentationTimeANDROID(display, window, pts * 1000L));
        require(eglSwapBuffers(display, window));
    }

    public void close() {
        if (surface != null) surface.release();
        if (tex != null) tex.release();
        if (!EGL_NO_DISPLAY.equals(display)) {
            eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
            if (!EGL_NO_SURFACE.equals(window)) eglDestroySurface(display, window);
            if (!EGL_NO_CONTEXT.equals(context)) eglDestroyContext(display, context);
            eglReleaseThread();
            eglTerminate(display);
        }
        if (target != null) target.release();
    }
}
