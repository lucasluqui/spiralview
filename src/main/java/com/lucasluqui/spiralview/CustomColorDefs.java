package com.lucasluqui.spiralview;

import java.awt.Color;
import java.io.InputStream;

import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import com.threerings.media.image.ColorPository;

import static com.lucasluqui.spiralview.Log.log;

/**
 * Adds spiralview's own colors to the game's colordefs as they're loaded.
 *
 * <p>The colors are read from {@link #PATH}, which follows the format of the game's colordefs XML.
 * A class the game already defines only needs its {@code classId}; a class doesn't need every
 * attribute. Colors the game also defines are left as the game has them.
 */
public class CustomColorDefs
{
  /**
   * Adds the custom colors to a pository loaded from the game's colordefs.
   */
  public static void apply (ColorPository pository)
  {
    try (InputStream in = CustomColorDefs.class.getClassLoader().getResourceAsStream(PATH)) {
      if (in == null) {
        log.warning("Custom colordefs not found.", "path", PATH);
        return;
      }
      DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
      factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
      Document doc = factory.newDocumentBuilder().parse(in);
      int added = 0;
      NodeList classes = doc.getDocumentElement().getElementsByTagName("class");
      for (int ii = 0; ii < classes.getLength(); ii++) {
        added += applyClass(pository, (Element)classes.item(ii));
      }
      log.info("Added custom colors.", "count", added);
    } catch (Exception e) {
      log.warning("Failed to add custom colors.", "path", PATH, e);
    }
  }

  /**
   * Adds a class's colors, creating the class if the game doesn't define it.
   *
   * @return the number of colors added.
   */
  protected static int applyClass (ColorPository pository, Element element)
  {
    int classId = Integer.parseInt(element.getAttribute("classId").trim());
    ColorPository.ClassRecord crec = pository.getClassRecord(classId);
    if (crec == null) {
      crec = new ColorPository.ClassRecord();
      crec.classId = classId;
      crec.name = element.getAttribute("name");
      crec.source = Color.decode(element.getAttribute("source").trim());
      crec.range = floats(element.getAttribute("range"));
      crec.starter = Boolean.parseBoolean(element.getAttribute("starter").trim());
      if (element.hasAttribute("defaultId")) {
        crec.defaultId = Integer.parseInt(element.getAttribute("defaultId").trim());
      }
      pository.addClass(crec);
    }
    int added = 0;
    NodeList colors = element.getElementsByTagName("color");
    for (int ii = 0; ii < colors.getLength(); ii++) {
      Element color = (Element)colors.item(ii);
      ColorPository.ColorRecord record = new ColorPository.ColorRecord();
      record.colorId = Integer.parseInt(color.getAttribute("colorId").trim());
      record.name = color.getAttribute("name");
      record.offsets = floats(color.getAttribute("offsets"));
      // colors inherit their class's starter setting unless they set their own, as in the game's
      record.starter = color.hasAttribute("starter") ?
        Boolean.parseBoolean(color.getAttribute("starter").trim()) : crec.starter;
      // (the pository refuses, and logs, colors the game already defines)
      int before = crec.colors.size();
      crec.addColor(record);
      added += crec.colors.size() - before;
    }
    return added;
  }

  /**
   * Parses a comma-separated list of floats, such as {@code "0.1, -0.2, 0.0"}.
   */
  protected static float[] floats (String value)
  {
    String[] parts = value.split(",");
    float[] values = new float[parts.length];
    for (int ii = 0; ii < parts.length; ii++) {
      values[ii] = Float.parseFloat(parts[ii].trim());
    }
    return values;
  }

  /** The class path location of the custom colors. */
  public static final String PATH = "rsrc/config/media/colordefs-custom.xml";
}
