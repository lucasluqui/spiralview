package com.lucasluqui.spiralview;

import java.nio.FloatBuffer;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GLCapabilities;

import com.threerings.opengl.renderer.Renderer;

/**
 * Lets a second {@link Renderer} use an OpenGL context that already has one.
 *
 * <p>Renderers only make the calls that change something from what they last set, so each has to find
 * the context the way it believes it to be. Creating one of these sets aside the state left by the
 * first renderer and puts back OpenGL's defaults, which is what a new renderer expects. What renderers
 * can be told to forget is left for {@link #invalidate} instead.
 */
public class SharedGLState
{
  /**
   * Has a renderer apply all of its state again rather than count on what it set before.
   */
  public static void invalidate (Renderer renderer)
  {
    renderer.bindDefaultVao();
    renderer.invalidateAlphaState();
    renderer.invalidateArrayState();
    renderer.invalidateColorState();
    renderer.invalidateColorMaskState();
    renderer.invalidateCullState();
    renderer.invalidateDepthState();
    renderer.invalidateFogState();
    renderer.invalidateLightState();
    renderer.invalidateLineState();
    renderer.invalidateMaterialState();
    renderer.invalidatePointState();
    renderer.invalidatePolygonState();
    renderer.invalidateShaderState();
    renderer.invalidateStencilState();
    renderer.invalidateTextureState();
    renderer.invalidateTransformState();
  }

  /**
   * Sets the state aside. The context must be current, here and in {@link #restore}.
   */
  public SharedGLState ()
  {
    GLCapabilities caps = GL.getCapabilities();
    // macOS only has the version 2.1 of the legacy profile, and calling what's missing crashes
    _programs = caps.OpenGL20;
    _framebuffers = caps.OpenGL30 || caps.GL_ARB_framebuffer_object;
    _vertexArrays = caps.OpenGL30 || caps.GL_ARB_vertex_array_object;

    _program = _programs ? GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM) : 0;
    _framebuffer = _framebuffers ? GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING) : 0;
    _renderbuffer = _framebuffers ? GL11.glGetInteger(GL30.GL_RENDERBUFFER_BINDING) : 0;
    _arrayBuffer = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
    GL11.glGetFloatv(GL11.GL_PROJECTION_MATRIX, _projection);
    GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
    GL11.glPushClientAttrib(GL11.GL_CLIENT_ALL_ATTRIB_BITS);

    // the defaults of everything that invalidating a renderer doesn't cover
    if (_programs) {
      GL20.glUseProgram(0);
    }
    if (_framebuffers) {
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
      GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, 0);
    }
    if (_vertexArrays) {
      GL30.glBindVertexArray(0);
    }
    GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
    GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 0);
    GL13.glClientActiveTexture(GL13.GL_TEXTURE0);
    GL13.glActiveTexture(GL13.GL_TEXTURE0);
    GL11.glClearColor(0f, 0f, 0f, 0f);
    GL11.glClearDepth(1.0);
    GL11.glClearStencil(0);
    GL11.glFrontFace(GL11.GL_CCW);
    GL11.glDisable(GL11.GL_SCISSOR_TEST);
    GL11.glDisable(GL11.GL_NORMALIZE);
    GL11.glDisable(GL12.GL_RESCALE_NORMAL);
    for (int ii = 0, nn = GL11.glGetInteger(GL11.GL_MAX_CLIP_PLANES); ii < nn; ii++) {
      GL11.glDisable(GL11.GL_CLIP_PLANE0 + ii);
    }
    GL11.glMatrixMode(GL11.GL_PROJECTION);
    GL11.glLoadIdentity();
    GL11.glMatrixMode(GL11.GL_MODELVIEW);
    GL11.glLoadIdentity();
  }

  /**
   * Gets the context ready for a renderer that was just initialized.
   */
  public static void adopt (Renderer renderer)
  {
    // it takes the scissor box to cover the whole surface
    GL11.glScissor(0, 0, renderer.getWidth(), renderer.getHeight());
    invalidate(renderer);
  }

  /**
   * Puts the state back. The renderer it belongs to must be invalidated after.
   */
  public void restore ()
  {
    // (matrices aren't among the attributes, but the matrix mode is)
    GL11.glMatrixMode(GL11.GL_PROJECTION);
    GL11.glLoadMatrixf(_projection);
    if (_vertexArrays) {
      GL30.glBindVertexArray(0);
    }
    GL11.glPopClientAttrib();
    GL11.glPopAttrib();
    GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, _arrayBuffer);
    if (_framebuffers) {
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, _framebuffer);
      GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, _renderbuffer);
    }
    if (_programs) {
      GL20.glUseProgram(_program);
    }
  }

  /** What the context supports. */
  protected final boolean _programs, _framebuffers, _vertexArrays;

  /** The state that isn't among OpenGL's attribute groups. */
  protected final int _program, _framebuffer, _renderbuffer, _arrayBuffer;
  protected final FloatBuffer _projection = BufferUtils.createFloatBuffer(16);
}
