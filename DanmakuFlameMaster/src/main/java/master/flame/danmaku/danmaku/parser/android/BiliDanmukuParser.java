/*
 * Copyright (C) 2013 Chen Hui <calmer91@gmail.com>
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package master.flame.danmaku.danmaku.parser.android;

import android.graphics.Color;

import org.json.JSONArray;
import org.json.JSONException;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.DefaultHandler;
import org.xml.sax.helpers.XMLReaderFactory;

import java.io.IOException;
import java.util.Locale;

import master.flame.danmaku.danmaku.model.AlphaValue;
import master.flame.danmaku.danmaku.model.BaseDanmaku;
import master.flame.danmaku.danmaku.model.Duration;
import master.flame.danmaku.danmaku.model.SpecialDanmaku;
import master.flame.danmaku.danmaku.model.android.Danmakus;
import master.flame.danmaku.danmaku.parser.BaseDanmakuParser;
import master.flame.danmaku.danmaku.parser.DanmakuFactory;

public class BiliDanmukuParser extends BaseDanmakuParser {

    static {
        System.setProperty("org.xml.sax.driver", "org.xmlpull.v1.sax2.Driver");
    }

    @Override
    public Danmakus parse() {

        if (mDataSource != null) {
            AndroidFileSource source = (AndroidFileSource) mDataSource;
            try {
                XMLReader xmlReader = XMLReaderFactory.createXMLReader();
                XmlContentHandler contentHandler = new XmlContentHandler();
                xmlReader.setContentHandler(contentHandler);
                xmlReader.parse(new InputSource(source.data()));
                return contentHandler.getResult();
            } catch (SAXException e) {
                e.printStackTrace();
            } catch (IOException e) {
                e.printStackTrace();
            }

        }

        return null;
    }

    public class XmlContentHandler extends DefaultHandler {

        private static final String TRUE_STRING = "true";

        public Danmakus result = null;

        public BaseDanmaku item = null;

        public boolean completed = false;

        public int index = 0;

        private final StringBuilder body = new StringBuilder();

        public Danmakus getResult() {
            return result;
        }

        @Override
        public void startDocument() throws SAXException {
            result = new Danmakus();
        }

        @Override
        public void endDocument() throws SAXException {
            completed = true;
        }

        private boolean isDanmakuTag(String localName, String qName) {
            return localName != null && localName.length() != 0
                    ? "d".equalsIgnoreCase(localName) : "d".equalsIgnoreCase(qName);
        }

        @Override
        public void startElement(String uri, String localName, String qName, Attributes attributes)
                throws SAXException {
            if (!isDanmakuTag(localName, qName)) {
                return;
            }
            String pValue = attributes.getValue("p");
            if (pValue == null) {
                return;
            }
            int comma1 = pValue.indexOf(',');
            int comma2 = comma1 < 0 ? -1 : pValue.indexOf(',', comma1 + 1);
            int comma3 = comma2 < 0 ? -1 : pValue.indexOf(',', comma2 + 1);
            if (comma3 < 0) {
                return;
            }
            int comma4 = pValue.indexOf(',', comma3 + 1);
            item = null;
            body.setLength(0);
            try {
                long time = (long) (Float.parseFloat(pValue.substring(0, comma1)) * 1000);
                int type = Integer.parseInt(pValue.substring(comma1 + 1, comma2));
                float textSize = Float.parseFloat(pValue.substring(comma2 + 1, comma3));
                int color = Integer.parseInt(comma4 < 0
                        ? pValue.substring(comma3 + 1)
                        : pValue.substring(comma3 + 1, comma4)) | 0xFF000000;
                item = DanmakuFactory.createDanmaku(type, mDisp);
                if (item != null) {
                    item.time = time;
                    item.textSize = textSize * (mDispDensity - 0.6f);
                    item.textColor = color;
                    item.textShadowColor = color <= Color.BLACK ? Color.WHITE : Color.BLACK;
                }
            } catch (NumberFormatException e) {
                item = null;
            }
        }

        @Override
        public void endElement(String uri, String localName, String qName) throws SAXException {
            if (item == null || !isDanmakuTag(localName, qName)) return;
            String text = body.toString();
            if (item instanceof SpecialDanmaku) {
                if (!parseSpecial((SpecialDanmaku) item, text.trim())) {
                    item = null;
                    return;
                }
            } else {
                DanmakuFactory.fillText(item, decodeXmlString(text));
            }
            item.index = index++;
            if (item.duration != null) {
                item.setTimer(mTimer);
                result.addItem(item);
            }
            item = null;
        }

        @Override
        public void characters(char[] ch, int start, int length) {
            // SAX may split one JSON value across text, entity and CDATA callbacks.
            if (item != null) body.append(ch, start, length);
        }

        private boolean parseSpecial(SpecialDanmaku danmaku, String text) {
            try {
                JSONArray values = new JSONArray(text);
                if (values.length() < 5) return false;
                float width = DanmakuFactory.BILI_PLAYER_WIDTH;
                float height = DanmakuFactory.BILI_PLAYER_HEIGHT;
                float beginX = playerCoordinate(values.get(0).toString(), width);
                float beginY = playerCoordinate(values.get(1).toString(), height);
                float endX = values.length() >= 8 ? playerCoordinate(values.get(7).toString(), width) : beginX;
                float endY = values.length() >= 9 ? playerCoordinate(values.get(8).toString(), height) : beginY;
                String[] alpha = values.get(2).toString().split("-", 2);
                int beginAlpha = (int) (AlphaValue.MAX * safeParseFloat(alpha[0]));
                int endAlpha = alpha.length > 1 ? (int) (AlphaValue.MAX * safeParseFloat(alpha[1])) : beginAlpha;
                long duration = (long) (safeParseFloat(values.get(3).toString()) * 1000);
                if (duration <= 0) return false;
                long moveDuration = (long) values.optDouble(9, duration);
                long moveDelay = (long) values.optDouble(10, 0);
                danmaku.duration = new Duration(duration);
                danmaku.rotationZ = (float) values.optDouble(5, 0);
                danmaku.rotationY = (float) values.optDouble(6, 0);
                DanmakuFactory.fillText(danmaku, values.getString(4));
                danmaku.setViewportReference(width, height);
                DanmakuFactory.fillTranslationData(danmaku, beginX, beginY, endX, endY,
                        moveDuration, moveDelay, 1f, 1f);
                DanmakuFactory.fillAlphaData(danmaku, beginAlpha, endAlpha, duration);
                if (TRUE_STRING.equals(values.optString(11))) danmaku.textShadowColor = Color.TRANSPARENT;
                readMotionPath(danmaku, values.optString(14));
                return true;
            } catch (JSONException | NumberFormatException e) {
                return false;
            }
        }

        private void readMotionPath(SpecialDanmaku danmaku, String path) {
            if (!path.startsWith("M") || path.length() < 2) return;
            String[] segments = path.substring(1).split("L", -1);
            float[][] points = new float[segments.length][2];
            try {
                for (int i = 0; i < segments.length; i++) {
                    String[] coordinates = segments[i].split(",");
                    if (coordinates.length != 2) return;
                    // Motion-path points are already in the reference player's pixels.
                    points[i][0] = finiteFloat(coordinates[0]);
                    points[i][1] = finiteFloat(coordinates[1]);
                }
            } catch (NumberFormatException e) {
                return; // Keep start/end translation if the optional path is malformed.
            }
            danmaku.setLinePathData(points);
        }

        private String decodeXmlString(String title) {
            if (title.contains("&amp;")) {
                title = title.replace("&amp;", "&");
            }
            if (title.contains("&quot;")) {
                title = title.replace("&quot;", "\"");
            }
            if (title.contains("&gt;")) {
                title = title.replace("&gt;", ">");
            }
            if (title.contains("&lt;")) {
                title = title.replace("&lt;", "<");
            }
            return title;
        }

    }

    private static float playerCoordinate(String text, float extent) {
        float value = finiteFloat(text);
        // Bilibili accepts percentages per axis, in both JSON numbers and numeric strings.
        // Preserve integer pixel values (including "1") used by old comments.
        if ((value > -1f && value < 1f) || (Math.abs(value) == 1f && text.indexOf('.') >= 0)) {
            return value * extent;
        }
        return value;
    }

    private static float finiteFloat(String text) {
        float value = Float.parseFloat(text);
        if (Float.isNaN(value) || Float.isInfinite(value)) throw new NumberFormatException(text);
        return value;
    }

    private static float safeParseFloat(String s) {
        if (s == null || s.length() == 0) return 0f;
        try {
            return Float.parseFloat(s);
        } catch (NumberFormatException e) {
            return 0f;
        }
    }
}
