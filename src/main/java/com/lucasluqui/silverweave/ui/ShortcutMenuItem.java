package com.lucasluqui.silverweave.ui;

import java.awt.Component;
import java.awt.KeyboardFocusManager;
import java.awt.event.KeyEvent;

import javax.swing.Action;
import javax.swing.JMenuItem;
import javax.swing.KeyStroke;
import javax.swing.text.JTextComponent;

/**
 * To keep plain key shortcuts off while typing in search fields...
 */
public class ShortcutMenuItem extends JMenuItem
{
  public ShortcutMenuItem (Action action)
  {
    super(action);
  }

  @Override
  protected boolean processKeyBinding (KeyStroke stroke, KeyEvent event, int condition,
    boolean pressed)
  {
    return !isTyping(event) && super.processKeyBinding(stroke, event, condition, pressed);
  }

  /**
   * Checks whether a key types a character into a text field.
   */
  protected static boolean isTyping (KeyEvent event)
  {
    Component focus = KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
    return focus instanceof JTextComponent && ((JTextComponent)focus).isEditable() &&
      event.getKeyChar() != KeyEvent.CHAR_UNDEFINED &&
      !event.isControlDown() && !event.isAltDown() && !event.isMetaDown();
  }
}
