// SPDX-License-Identifier: GPL-3.0-only
package com.flipduo.module;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Resolves WeType's UIUtil/model.Q/mode-guard symbols dynamically from loaded APK/DEX files using
 * stable log strings and bytecode structure, surviving upgrades, downgrades, multidex shifts and
 * Tinker hotpatches. Holds at most one DEX buffer in memory at a time and caches results by file stamp.
 */
final class CoverWeTypeDex {
    private static final int MAX_DEX_BYTES = 48 * 1024 * 1024;
    private static final String CACHE_FILE = "flipduo_wt_symbols_v2.txt";
    private static final Pattern DEX_PATH = Pattern.compile("\"([^\"\\r\\n]+\\.(?:apk|dex|jar|zip))\"");
    private static final int[] OPCODE_WIDTH = new int[256];

    private static final String ANCHOR_UI = "WxIme.WxImeUIUtil";
    private static final String ANCHOR_APP_W = "AppScreenWidthCacheItem: ";
    private static final String ANCHOR_SCR_W = "ScreenWidthCacheItem: ";
    private static final String ANCHOR_H_SCALE = "HeightScaleCacheItem:";
    private static final String ANCHOR_Q = "ImeLocalExtendKeyboardPadding(height:";
    private static final String ANCHOR_RESET = "reset ifInitInputView:";

    static {
        Arrays.fill(OPCODE_WIDTH, 1);
        for (int op : new int[]{0x02, 0x05, 0x08, 0x13, 0x15, 0x16, 0x19, 0x1a, 0x1c, 0x1f, 0x20, 0x22, 0x23, 0x29}) OPCODE_WIDTH[op] = 2;
        for (int op = 0x2d; op <= 0x3d; op++) OPCODE_WIDTH[op] = 2;
        for (int op = 0x44; op <= 0x6d; op++) OPCODE_WIDTH[op] = 2;
        for (int op = 0x90; op <= 0xaf; op++) OPCODE_WIDTH[op] = 2;
        for (int op = 0xd0; op <= 0xe2; op++) OPCODE_WIDTH[op] = 2;
        for (int op : new int[]{0x03, 0x06, 0x09, 0x14, 0x17, 0x1b, 0x24, 0x25, 0x26, 0x2a, 0x2b, 0x2c, 0xfa, 0xfc, 0xfd}) OPCODE_WIDTH[op] = 3;
        for (int op = 0x6e; op <= 0x78; op++) OPCODE_WIDTH[op] = 3;
        OPCODE_WIDTH[0x18] = 5;
        OPCODE_WIDTH[0xfb] = 4;
        OPCODE_WIDTH[0xfe] = 2;
        OPCODE_WIDTH[0xff] = 2;
    }

    record Guard(String className, String singletonField, String methodName) {
        boolean valid() { return notEmpty(className) && notEmpty(singletonField) && notEmpty(methodName); }
    }

    record Symbols(
            String uiClass, String uiSingleton,
            String appScreenWidth, String screenWidth,
            String widthScale, String heightScale, String minScale,
            String padding, String keyboardType,
            String modelQ, String qHeight, String qBottom,
            String resetAndRebuild,
            List<Guard> guards) {

        boolean complete() {
            if (guards == null || guards.isEmpty() || guards.size() > 4) return false;
            for (String s : fixedFields()) if (!notEmpty(s)) return false;
            for (Guard g : guards) if (g == null || !g.valid()) return false;
            return true;
        }

        String[] fixedFields() {
            return new String[]{
                    uiClass, uiSingleton, appScreenWidth, screenWidth, widthScale, heightScale, minScale,
                    padding, keyboardType, modelQ, qHeight, qBottom, resetAndRebuild};
        }
    }

    record Result(Symbols symbols, boolean fromCache) { }

    private record DexLoc(File file, String entry) { }

    private record QInfo(String desc, String heightField, String bottomField) { }

    static Result resolve(Context context, ClassLoader loader, long versionCode) {
        List<File> sources = dexSources(context, loader);
        if (sources.isEmpty()) return null;
        String stamp = buildStamp(versionCode, sources);
        File cache = cacheFile(context);
        Symbols cached = readCache(cache, stamp);
        if (cached != null) return new Result(cached, true);
        Symbols resolved = resolveFromFiles(sources);
        if (resolved != null) {
            writeCache(cache, stamp, resolved);
            return new Result(resolved, false);
        }
        return null;
    }

    static Symbols resolveFromFiles(List<File> sources) {
        List<DexLoc> locs = enumerateDexes(sources);
        if (locs.isEmpty()) return null;

        String uiDesc = null, appWDesc = null, scrWDesc = null, hScaleDesc = null;
        DexLoc uiLoc = null;
        QInfo qInfo = null;

        for (DexLoc loc : locs) {
            byte[] data = readDexLoc(loc);
            if (!isDex(data)) continue;
            Dex d = new Dex(data);
            int sUi = uiDesc == null ? d.findStringId(ANCHOR_UI) : -1;
            int sAppW = appWDesc == null ? d.findStringId(ANCHOR_APP_W) : -1;
            int sScrW = scrWDesc == null ? d.findStringId(ANCHOR_SCR_W) : -1;
            int sHScale = hScaleDesc == null ? d.findStringId(ANCHOR_H_SCALE) : -1;
            int sQ = qInfo == null ? d.findStringId(ANCHOR_Q) : -1;
            if (sUi < 0 && sAppW < 0 && sScrW < 0 && sHScale < 0 && sQ < 0) continue;

            int uiTypeId = -1, uiClinitOfs = 0, qToStrOfs = 0;
            String qDescHere = null;
            for (int i = 0; i < d.classCount; i++) {
                int typeId = d.u32(d.classOff + 32 * i);
                int cd = d.u32(d.classOff + 32 * i + 24);
                if (cd == 0) continue;
                int[] pos = {cd};
                int sf = d.uleb(pos), inf = d.uleb(pos), dm = d.uleb(pos), vm = d.uleb(pos);
                for (int k = 0; k < 2 * (sf + inf); k++) d.uleb(pos);
                for (int c = 0; c < 2; c++) {
                    int count = c == 0 ? dm : vm;
                    for (int k = 0; k < count; k++) {
                        d.uleb(pos); d.uleb(pos);
                        int ofs = d.uleb(pos);
                        if (ofs == 0) continue;
                        int hit = d.matchAnchors(ofs, sUi, sAppW, sScrW, sHScale, sQ);
                        if (hit < 0) continue;
                        if (hit == sUi && uiDesc == null) {
                            uiDesc = d.typeDesc(typeId); uiLoc = loc; uiTypeId = typeId; uiClinitOfs = ofs;
                        } else if (hit == sAppW && appWDesc == null) {
                            appWDesc = d.typeDesc(typeId);
                        } else if (hit == sScrW && scrWDesc == null) {
                            scrWDesc = d.typeDesc(typeId);
                        } else if (hit == sHScale && hScaleDesc == null) {
                            hScaleDesc = d.typeDesc(typeId);
                        } else if (hit == sQ && qInfo == null) {
                            qDescHere = d.typeDesc(typeId); qToStrOfs = ofs;
                        }
                    }
                }
            }
            if (qInfo == null && qDescHere != null && qToStrOfs != 0) {
                List<Integer> igets = d.collectOps(qToStrOfs, 0x52);
                if (igets.size() >= 2) qInfo = new QInfo(qDescHere, d.fieldName(igets.get(0)), d.fieldName(igets.get(1)));
            }
            if (uiDesc != null && appWDesc != null && scrWDesc != null && hScaleDesc != null && qInfo != null) {
                if (loc.equals(uiLoc) && uiTypeId >= 0 && uiClinitOfs != 0) {
                    return finishResolve(d, uiTypeId, uiClinitOfs, appWDesc, scrWDesc, hScaleDesc, qInfo, locs, uiLoc);
                }
                break;
            }
        }
        if (uiLoc == null || uiDesc == null || appWDesc == null || scrWDesc == null || hScaleDesc == null || qInfo == null)
            return null;

        byte[] uiBytes = readDexLoc(uiLoc);
        if (!isDex(uiBytes)) return null;
        Dex uiDex = new Dex(uiBytes);
        int sUi = uiDex.findStringId(ANCHOR_UI);
        if (sUi < 0) return null;
        int uiTypeId = -1, uiClinitOfs = 0;
        for (int i = 0; i < uiDex.classCount; i++) {
            int typeId = uiDex.u32(uiDex.classOff + 32 * i);
            if (!uiDesc.equals(uiDex.typeDesc(typeId))) continue;
            int cd = uiDex.u32(uiDex.classOff + 32 * i + 24);
            if (cd == 0) break;
            int[] pos = {cd};
            int sf = uiDex.uleb(pos), inf = uiDex.uleb(pos), dm = uiDex.uleb(pos), vm = uiDex.uleb(pos);
            for (int k = 0; k < 2 * (sf + inf); k++) uiDex.uleb(pos);
            for (int c = 0; c < 2; c++) {
                int count = c == 0 ? dm : vm;
                for (int k = 0; k < count; k++) {
                    uiDex.uleb(pos); uiDex.uleb(pos);
                    int ofs = uiDex.uleb(pos);
                    if (ofs != 0 && uiDex.containsString(ofs, sUi)) { uiTypeId = typeId; uiClinitOfs = ofs; break; }
                }
            }
            break;
        }
        if (uiTypeId < 0 || uiClinitOfs == 0) return null;
        return finishResolve(uiDex, uiTypeId, uiClinitOfs, appWDesc, scrWDesc, hScaleDesc, qInfo, locs, uiLoc);
    }

    static Symbols resolveFromDex(byte[] b) {
        if (!isDex(b)) return null;
        Dex d = new Dex(b);
        int sUi = d.findStringId(ANCHOR_UI);
        int sAppW = d.findStringId(ANCHOR_APP_W);
        int sScrW = d.findStringId(ANCHOR_SCR_W);
        int sHScale = d.findStringId(ANCHOR_H_SCALE);
        int sQ = d.findStringId(ANCHOR_Q);
        if (sUi < 0 || sAppW < 0 || sScrW < 0 || sHScale < 0 || sQ < 0) return null;

        int uiTypeId = -1, uiClinitOfs = 0, qToStrOfs = 0;
        String appWDesc = null, scrWDesc = null, hScaleDesc = null, qDesc = null;
        for (int i = 0; i < d.classCount; i++) {
            int typeId = d.u32(d.classOff + 32 * i);
            int cd = d.u32(d.classOff + 32 * i + 24);
            if (cd == 0) continue;
            int[] pos = {cd};
            int sf = d.uleb(pos), inf = d.uleb(pos), dm = d.uleb(pos), vm = d.uleb(pos);
            for (int k = 0; k < 2 * (sf + inf); k++) d.uleb(pos);
            for (int c = 0; c < 2; c++) {
                int count = c == 0 ? dm : vm;
                for (int k = 0; k < count; k++) {
                    d.uleb(pos); d.uleb(pos);
                    int ofs = d.uleb(pos);
                    if (ofs == 0) continue;
                    int hit = d.matchAnchors(ofs, sUi, sAppW, sScrW, sHScale, sQ);
                    if (hit == sUi) { uiTypeId = typeId; uiClinitOfs = ofs; }
                    else if (hit == sAppW) appWDesc = d.typeDesc(typeId);
                    else if (hit == sScrW) scrWDesc = d.typeDesc(typeId);
                    else if (hit == sHScale) hScaleDesc = d.typeDesc(typeId);
                    else if (hit == sQ) { qDesc = d.typeDesc(typeId); qToStrOfs = ofs; }
                }
            }
        }
        if (uiTypeId < 0 || uiClinitOfs == 0 || appWDesc == null || scrWDesc == null || hScaleDesc == null || qDesc == null || qToStrOfs == 0)
            return null;
        List<Integer> qIgets = d.collectOps(qToStrOfs, 0x52);
        if (qIgets.size() < 2) return null;
        QInfo qInfo = new QInfo(qDesc, d.fieldName(qIgets.get(0)), d.fieldName(qIgets.get(1)));
        return finishResolve(d, uiTypeId, uiClinitOfs, appWDesc, scrWDesc, hScaleDesc, qInfo, Collections.emptyList(), null);
    }

    private static Symbols finishResolve(
            Dex d, int uiTypeId, int uiClinitOfs,
            String appWDesc, String scrWDesc, String hScaleDesc, QInfo qInfo,
            List<DexLoc> allLocs, DexLoc uiLoc) {
        int sReset = d.findStringId(ANCHOR_RESET);
        if (sReset < 0) return null;

        String uiDesc = d.typeDesc(uiTypeId);
        String uiInnerPrefix = uiDesc.substring(0, uiDesc.length() - 1) + "$";

        // Collect UIUtil fields/methods and all UIUtil inner-class methods in one pass over uiDex.
        int[] uiFields = null;
        List<int[]> uiMethods = null;
        Map<String, List<int[]>> innerMethods = new HashMap<>();
        for (int i = 0; i < d.classCount; i++) {
            int typeId = d.u32(d.classOff + 32 * i);
            String desc = d.typeDesc(typeId);
            boolean isUi = typeId == uiTypeId;
            if (!isUi && !desc.startsWith(uiInnerPrefix)) continue;
            int cd = d.u32(d.classOff + 32 * i + 24);
            if (cd == 0) continue;
            int[] pos = {cd};
            int sf = d.uleb(pos), inf = d.uleb(pos), dm = d.uleb(pos), vm = d.uleb(pos);
            if (isUi) {
                uiFields = new int[sf + inf];
                int fi = 0;
                for (int c = 0; c < 2; c++) {
                    int count = c == 0 ? sf : inf;
                    int idx = 0;
                    for (int k = 0; k < count; k++) { idx += d.uleb(pos); d.uleb(pos); uiFields[fi++] = idx; }
                }
            } else {
                for (int k = 0; k < 2 * (sf + inf); k++) d.uleb(pos);
            }
            List<int[]> mlist = new ArrayList<>(dm + vm);
            for (int c = 0; c < 2; c++) {
                int count = c == 0 ? dm : vm;
                int idx = 0;
                for (int k = 0; k < count; k++) {
                    idx += d.uleb(pos); d.uleb(pos);
                    mlist.add(new int[]{idx, d.uleb(pos)});
                }
            }
            if (isUi) uiMethods = mlist; else innerMethods.put(desc, mlist);
        }
        if (uiFields == null || uiMethods == null) return null;

        // 1. From UIUtil.<clinit>(), map instantiated inner descriptor -> static field id.
        Map<String, Integer> instToField = new HashMap<>();
        Map<Integer, String> fieldToInst = new HashMap<>();
        String lastNewDesc = null;
        for (int[] insn : d.walk(uiClinitOfs)) {
            if (insn[1] == 0x22) {
                String t = d.typeDesc(insn[2]);
                if (t.startsWith(uiInnerPrefix)) lastNewDesc = t;
            } else if (insn[1] == 0x69 && lastNewDesc != null) {
                int fid = insn[2];
                if (d.fieldOwner(fid) == uiTypeId) {
                    instToField.put(lastNewDesc, fid);
                    fieldToInst.put(fid, lastNewDesc);
                    lastNewDesc = null;
                }
            }
        }
        Integer fAppW = instToField.get(appWDesc);
        Integer fScrW = instToField.get(scrWDesc);
        Integer fHScale = instToField.get(hScaleDesc);
        if (fAppW == null || fScrW == null || fHScale == null) return null;

        String uiSingleton = null;
        for (int fid : uiFields) {
            if (d.fieldType(fid) == uiTypeId) { uiSingleton = d.fieldName(fid); break; }
        }
        if (uiSingleton == null) return null;

        // 2. Scan UIUtil methods for appScreenWidth, screenWidth, heightScale, padding, resetAndRebuild, and ()D candidates.
        String appWM = null, scrWM = null, hScaleM = null, paddingM = null, keyboardTypeDesc = null, resetM = null;
        int hScaleOfs = 0;
        Map<String, List<Integer>> zeroDoubleSgets = new HashMap<>();
        for (int[] m : uiMethods) {
            int mid = m[0], ofs = m[1];
            if (ofs == 0) continue;
            String mname = d.methodName(mid);
            String proto = d.methodProto(mid);
            if ("(Landroid/content/Context;ZZZZ)V".equals(proto) && d.containsString(ofs, sReset)) {
                resetM = mname;
            } else if ("(Z)I".equals(proto)) {
                List<Integer> sgets = d.collectOps(ofs, 0x62);
                if (sgets.contains(fAppW)) appWM = mname;
                if (sgets.contains(fScrW)) scrWM = mname;
            } else if ("()D".equals(proto)) {
                List<Integer> sgets = d.collectOps(ofs, 0x62);
                zeroDoubleSgets.put(mname, sgets);
                if (sgets.contains(fHScale)) { hScaleM = mname; hScaleOfs = ofs; }
            } else if (proto.startsWith("(L") && proto.endsWith(")" + qInfo.desc()) && proto.indexOf(';') == proto.indexOf(')') - 1) {
                paddingM = mname;
                keyboardTypeDesc = proto.substring(1, proto.indexOf(')'));
            }
        }
        if (appWM == null || scrWM == null || hScaleM == null || hScaleOfs == 0 || paddingM == null || resetM == null)
            return null;

        // 3. From heightScale (s0), find widthScale field and verify skip-on-true external mode guards via branch target.
        List<int[]> hInsns = d.walk(hScaleOfs);
        int fWScale = -1;
        for (int[] insn : hInsns) {
            if (insn[1] == 0x62) {
                int fid = insn[2];
                if (d.fieldOwner(fid) == uiTypeId && fid != fHScale && d.fieldType(fid) != uiTypeId) {
                    fWScale = fid;
                }
            }
        }
        if (fWScale < 0) return null;

        List<Guard> guards = new ArrayList<>();
        int pendingOwner = -1;
        String pendingField = null;
        for (int i = 0; i < hInsns.size(); i++) {
            int[] insn = hInsns.get(i);
            int op = insn[1];
            if (op == 0x62) {
                int fid = insn[2];
                int owner = d.fieldOwner(fid);
                if (owner != uiTypeId && d.fieldType(fid) == owner) {
                    pendingOwner = owner;
                    pendingField = d.fieldName(fid);
                } else {
                    pendingOwner = -1; pendingField = null;
                }
            } else if (op == 0x6e && pendingOwner >= 0) {
                int mid = insn[2];
                if (d.methodOwner(mid) == pendingOwner && "()Z".equals(d.methodProto(mid))) {
                    if (isTrueBypassGuard(hInsns, i, fWScale, fHScale)) {
                        guards.add(new Guard(toClassName(d.typeDesc(pendingOwner)), pendingField, d.methodName(mid)));
                    }
                    pendingOwner = -1; pendingField = null;
                }
            }
        }
        if (guards.isEmpty() || guards.size() > 4) return null;

        String wScaleM = null;
        for (Map.Entry<String, List<Integer>> e : zeroDoubleSgets.entrySet()) {
            if (e.getValue().size() == 1 && e.getValue().get(0) == fWScale) { wScaleM = e.getKey(); break; }
        }
        if (wScaleM == null) return null;

        // 4. Find minScale: ()D method whose cached inner class calls widthScale(), heightScale(), and Math.min(DD)D.
        String minScaleM = findMinScale(d, uiTypeId, wScaleM, hScaleM, zeroDoubleSgets, fieldToInst, innerMethods);
        if (minScaleM == null && !allLocs.isEmpty()) {
            // Cross-DEX fallback if minScale's inner class crossed a multidex boundary.
            minScaleM = findMinScaleCrossDex(allLocs, uiLoc, uiDesc, wScaleM, hScaleM, zeroDoubleSgets, fieldToInst);
        }
        if (minScaleM == null) return null;

        Symbols result = new Symbols(
                toClassName(uiDesc), uiSingleton,
                appWM, scrWM, wScaleM, hScaleM, minScaleM,
                paddingM, toClassName(keyboardTypeDesc),
                toClassName(qInfo.desc()), qInfo.heightField(), qInfo.bottomField(),
                resetM, Collections.unmodifiableList(guards));
        return result.complete() ? result : null;
    }

    /** Confirms that when the boolean call at hInsns[callIdx] returns true, control flows directly to fWScale rather than fHScale. */
    private static boolean isTrueBypassGuard(List<int[]> insns, int callIdx, int fWScale, int fHScale) {
        Map<Integer, Integer> cuToIndex = new HashMap<>(insns.size() * 2);
        for (int i = 0; i < insns.size(); i++) cuToIndex.put(insns.get(i)[0], i);
        for (int j = callIdx + 1; j < Math.min(insns.size(), callIdx + 4); j++) {
            int[] br = insns.get(j);
            int op = br[1];
            if (op != 0x38 && op != 0x39) continue;
            int trueCu = op == 0x39 ? br[2] : (j + 1 < insns.size() ? insns.get(j + 1)[0] : -1);
            return reachesField(insns, cuToIndex, trueCu, fWScale, fHScale);
        }
        return false;
    }

    private static boolean reachesField(List<int[]> insns, Map<Integer, Integer> cuToIndex, int startCu, int wantedFid, int stopFid) {
        Integer idx = cuToIndex.get(startCu);
        for (int step = 0; step < 8 && idx != null && idx >= 0 && idx < insns.size(); step++) {
            int[] in = insns.get(idx);
            int op = in[1];
            if (op == 0x62) {
                if (in[2] == wantedFid) return true;
                if (in[2] == stopFid) return false;
                idx++;
            } else if (op == 0x28 || op == 0x29 || op == 0x2a) {
                idx = cuToIndex.get(in[2]);
            } else if (op == 0x38 || op == 0x39 || op == 0x0e || op == 0x0f || op == 0x10 || op == 0x11) {
                return false;
            } else {
                idx++;
            }
        }
        return false;
    }

    private static String findMinScale(
            Dex d, int uiTypeId, String wScaleM, String hScaleM,
            Map<String, List<Integer>> zeroDoubleSgets, Map<Integer, String> fieldToInst,
            Map<String, List<int[]>> innerMethods) {
        for (Map.Entry<String, List<Integer>> e : zeroDoubleSgets.entrySet()) {
            if (e.getValue().size() != 1) continue;
            String innerDesc = fieldToInst.get(e.getValue().get(0));
            if (innerDesc == null) continue;
            String nestedPrefix = innerDesc.substring(0, innerDesc.length() - 1) + "$";
            for (Map.Entry<String, List<int[]>> imEntry : innerMethods.entrySet()) {
                String k = imEntry.getKey();
                if (!k.equals(innerDesc) && !k.startsWith(nestedPrefix)) continue;
                if (callsMinOfScales(d, imEntry.getValue(), uiTypeId, null, wScaleM, hScaleM)) return e.getKey();
            }
        }
        return null;
    }

    private static String findMinScaleCrossDex(
            List<DexLoc> allLocs, DexLoc skipLoc, String uiDesc, String wScaleM, String hScaleM,
            Map<String, List<Integer>> zeroDoubleSgets, Map<Integer, String> fieldToInst) {
        Map<String, String> candidateInners = new HashMap<>();
        for (Map.Entry<String, List<Integer>> e : zeroDoubleSgets.entrySet()) {
            if (e.getValue().size() != 1) continue;
            String innerDesc = fieldToInst.get(e.getValue().get(0));
            if (innerDesc != null) candidateInners.put(innerDesc, e.getKey());
        }
        if (candidateInners.isEmpty()) return null;
        for (DexLoc loc : allLocs) {
            if (loc.equals(skipLoc)) continue;
            byte[] data = readDexLoc(loc);
            if (!isDex(data)) continue;
            Dex d = new Dex(data);
            if (d.findStringId(uiDesc) < 0) continue;
            for (int i = 0; i < d.classCount; i++) {
                String desc = d.typeDesc(d.u32(d.classOff + 32 * i));
                String matchedMethod = null;
                for (Map.Entry<String, String> ce : candidateInners.entrySet()) {
                    String base = ce.getKey();
                    if (desc.equals(base) || desc.startsWith(base.substring(0, base.length() - 1) + "$")) {
                        matchedMethod = ce.getValue();
                        break;
                    }
                }
                if (matchedMethod == null) continue;
                int cd = d.u32(d.classOff + 32 * i + 24);
                if (cd == 0) continue;
                int[] pos = {cd};
                int sf = d.uleb(pos), inf = d.uleb(pos), dm = d.uleb(pos), vm = d.uleb(pos);
                for (int k = 0; k < 2 * (sf + inf); k++) d.uleb(pos);
                List<int[]> mlist = new ArrayList<>(dm + vm);
                for (int c = 0; c < 2; c++) {
                    int count = c == 0 ? dm : vm;
                    int idx = 0;
                    for (int k = 0; k < count; k++) { idx += d.uleb(pos); d.uleb(pos); mlist.add(new int[]{idx, d.uleb(pos)}); }
                }
                if (callsMinOfScales(d, mlist, -1, uiDesc, wScaleM, hScaleM)) return matchedMethod;
            }
        }
        return null;
    }

    private static boolean callsMinOfScales(Dex d, List<int[]> methods, int uiTypeId, String uiDesc, String wScaleM, String hScaleM) {
        for (int[] im : methods) {
            if (im[1] == 0 || !"()D".equals(d.methodProto(im[0]))) continue;
            boolean callsW = false, callsH = false, callsMin = false;
            for (int[] insn : d.walk(im[1])) {
                int op = insn[1];
                if (op != 0x6e && op != 0x71) continue;
                int mid = insn[2];
                int owner = d.methodOwner(mid);
                String mn = d.methodName(mid);
                String pr = d.methodProto(mid);
                boolean isUiOwner = uiTypeId >= 0 ? owner == uiTypeId : uiDesc.equals(d.typeDesc(owner));
                if (isUiOwner && "()D".equals(pr)) {
                    if (wScaleM.equals(mn)) callsW = true;
                    if (hScaleM.equals(mn)) callsH = true;
                } else if ("min".equals(mn) && "(DD)D".equals(pr) && "Ljava/lang/Math;".equals(d.typeDesc(owner))) {
                    callsMin = true;
                }
            }
            if (callsW && callsH && callsMin) return true;
        }
        return false;
    }

    private static List<File> dexSources(Context context, ClassLoader loader) {
        LinkedHashSet<String> paths = new LinkedHashSet<>();
        for (ClassLoader cl = loader; cl != null; cl = cl.getParent()) {
            String desc = cl.toString();
            if (desc.contains("BootClassLoader")) break;
            Matcher m = DEX_PATH.matcher(desc);
            while (m.find()) paths.add(m.group(1));
        }
        if (context != null) {
            ApplicationInfo info = context.getApplicationInfo();
            if (info != null) {
                if (info.sourceDir != null) paths.add(info.sourceDir);
                if (info.splitSourceDirs != null) paths.addAll(Arrays.asList(info.splitSourceDirs));
            }
        }
        List<File> files = new ArrayList<>();
        for (String path : paths) {
            File f = new File(path);
            if (f.isFile()) files.add(f);
        }
        return files;
    }

    private static List<DexLoc> enumerateDexes(List<File> sources) {
        List<DexLoc> locs = new ArrayList<>();
        for (File file : sources) {
            if (file == null || !file.isFile()) continue;
            if (file.getName().endsWith(".dex")) {
                locs.add(new DexLoc(file, null));
            } else {
                try (ZipFile zip = new ZipFile(file)) {
                    List<String> names = new ArrayList<>();
                    Enumeration<? extends ZipEntry> all = zip.entries();
                    while (all.hasMoreElements()) {
                        ZipEntry e = all.nextElement();
                        if (!e.isDirectory() && !e.getName().contains("/") && e.getName().endsWith(".dex"))
                            names.add(e.getName());
                    }
                    Collections.sort(names);
                    for (String name : names) locs.add(new DexLoc(file, name));
                } catch (IOException | RuntimeException ignored) { }
            }
        }
        return locs;
    }

    private static byte[] readDexLoc(DexLoc loc) {
        try {
            if (loc.entry() == null) {
                long len = loc.file().length();
                if (len <= 112 || len > MAX_DEX_BYTES) return null;
                try (InputStream in = new FileInputStream(loc.file())) { return readExact(in, (int) len); }
            }
            try (ZipFile zip = new ZipFile(loc.file())) {
                ZipEntry e = zip.getEntry(loc.entry());
                if (e == null) return null;
                long size = e.getSize();
                if (size >= 0 && (size <= 112 || size > MAX_DEX_BYTES)) return null;
                try (InputStream in = zip.getInputStream(e)) {
                    return size > 0 ? readExact(in, (int) size) : readBounded(in);
                }
            }
        } catch (IOException | RuntimeException ignored) { return null; }
    }

    private static boolean isDex(byte[] b) {
        return b != null && b.length >= 112 && b[0] == 'd' && b[1] == 'e' && b[2] == 'x' && b[3] == '\n';
    }

    private static File cacheFile(Context context) {
        if (context == null) return null;
        try {
            File dir = context.getCacheDir();
            return dir == null ? null : new File(dir, CACHE_FILE);
        } catch (RuntimeException ignored) { return null; }
    }

    private static String buildStamp(long versionCode, List<File> sources) {
        StringBuilder sb = new StringBuilder().append(versionCode);
        for (File f : sources) sb.append('|').append(f.getAbsolutePath()).append(':').append(f.length()).append(':').append(f.lastModified());
        return sb.toString();
    }

    private static Symbols readCache(File file, String expectedStamp) {
        if (file == null || !file.isFile()) return null;
        try {
            List<String> lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
            if (lines.size() < 15 || lines.size() > 18 || !expectedStamp.equals(lines.get(0))) return null;
            List<Guard> guards = new ArrayList<>();
            for (int i = 14; i < lines.size(); i++) {
                String[] parts = lines.get(i).split("\\|", -1);
                if (parts.length != 3) return null;
                guards.add(new Guard(parts[0], parts[1], parts[2]));
            }
            Symbols s = new Symbols(
                    lines.get(1), lines.get(2), lines.get(3), lines.get(4), lines.get(5), lines.get(6), lines.get(7),
                    lines.get(8), lines.get(9), lines.get(10), lines.get(11), lines.get(12), lines.get(13),
                    Collections.unmodifiableList(guards));
            return s.complete() ? s : null;
        } catch (IOException | RuntimeException ignored) { return null; }
    }

    private static void writeCache(File file, String stamp, Symbols symbols) {
        if (file == null) return;
        try {
            StringBuilder sb = new StringBuilder(stamp).append('\n');
            for (String s : symbols.fixedFields()) sb.append(s).append('\n');
            for (Guard g : symbols.guards()) sb.append(g.className()).append('|').append(g.singletonField()).append('|').append(g.methodName()).append('\n');
            Files.writeString(file.toPath(), sb.toString(), StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException ignored) { }
    }

    private static byte[] readExact(InputStream in, int size) throws IOException {
        byte[] data = new byte[size];
        int off = 0, n;
        while (off < size && (n = in.read(data, off, size - off)) >= 0) off += n;
        return off == size ? data : null;
    }

    private static byte[] readBounded(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(65536);
        byte[] buf = new byte[16384];
        int total = 0, n;
        while ((n = in.read(buf)) >= 0) {
            total += n;
            if (total > MAX_DEX_BYTES) return null;
            out.write(buf, 0, n);
        }
        return total > 112 ? out.toByteArray() : null;
    }

    private static boolean notEmpty(String s) { return s != null && !s.isEmpty(); }

    private static String toClassName(String descriptor) {
        return descriptor.substring(1, descriptor.length() - 1).replace('/', '.');
    }

    private static final class Dex {
        final byte[] b;
        final int stringCount, stringOff, typeOff, protoOff, fieldOff, methodOff, classCount, classOff;

        Dex(byte[] b) {
            this.b = b;
            stringCount = u32(56); stringOff = u32(60);
            typeOff = u32(68); protoOff = u32(76);
            fieldOff = u32(84); methodOff = u32(92);
            classCount = u32(96); classOff = u32(100);
        }

        int u16(int at) { return (b[at] & 0xff) | ((b[at + 1] & 0xff) << 8); }
        int s16(int at) { return (short) u16(at); }
        int u32(int at) { return (b[at] & 0xff) | ((b[at + 1] & 0xff) << 8) | ((b[at + 2] & 0xff) << 16) | ((b[at + 3] & 0xff) << 24); }
        int uleb(int[] pos) {
            int p = pos[0], v = 0, shift = 0;
            while (true) {
                int c = b[p++] & 0xff;
                v |= (c & 0x7f) << shift;
                if (c < 0x80) { pos[0] = p; return v; }
                shift += 7;
            }
        }

        int stringStart(int id) {
            int p = u32(stringOff + 4 * id);
            while ((b[p++] & 0x80) != 0) { }
            return p;
        }

        String stringAt(int id) {
            int start = stringStart(id), end = start;
            while (b[end] != 0) end++;
            return new String(b, start, end - start, StandardCharsets.UTF_8);
        }

        int findStringId(String target) {
            int lo = 0, hi = stringCount - 1;
            while (lo <= hi) {
                int mid = (lo + hi) >>> 1;
                int cmp = compareMutf8(stringStart(mid), target);
                if (cmp == 0) return mid;
                if (cmp < 0) lo = mid + 1; else hi = mid - 1;
            }
            return -1;
        }

        /** DEX string_ids are ordered by UTF-16 code units decoded from MUTF-8. */
        private int compareMutf8(int p, String target) {
            int len = target.length();
            for (int i = 0; i < len; i++) {
                int c0 = b[p] & 0xff;
                if (c0 == 0) return -1;
                int ch;
                if (c0 < 0x80) {
                    ch = c0; p++;
                } else if ((c0 & 0xe0) == 0xc0) {
                    ch = ((c0 & 0x1f) << 6) | (b[p + 1] & 0x3f);
                    p += 2;
                } else {
                    ch = ((c0 & 0x0f) << 12) | ((b[p + 1] & 0x3f) << 6) | (b[p + 2] & 0x3f);
                    p += 3;
                }
                int diff = ch - target.charAt(i);
                if (diff != 0) return diff;
            }
            return (b[p] & 0xff) == 0 ? 0 : 1;
        }

        String typeDesc(int typeId) { return stringAt(u32(typeOff + 4 * typeId)); }
        int fieldOwner(int fid) { return u16(fieldOff + 8 * fid); }
        int fieldType(int fid) { return u16(fieldOff + 8 * fid + 2); }
        String fieldName(int fid) { return stringAt(u32(fieldOff + 8 * fid + 4)); }
        int methodOwner(int mid) { return u16(methodOff + 8 * mid); }
        String methodName(int mid) { return stringAt(u32(methodOff + 8 * mid + 4)); }

        String methodProto(int mid) {
            int pid = u16(methodOff + 8 * mid + 2);
            int ret = u32(protoOff + 12 * pid + 4);
            int params = u32(protoOff + 12 * pid + 8);
            StringBuilder sb = new StringBuilder("(");
            if (params != 0) {
                int count = u32(params);
                for (int i = 0; i < count; i++) sb.append(typeDesc(u16(params + 4 + 2 * i)));
            }
            return sb.append(')').append(typeDesc(ret)).toString();
        }

        int matchAnchors(int ofs, int a, int bId, int c, int dId, int e) {
            int end = ofs + 16 + 2 * u32(ofs + 12);
            int p = ofs + 16;
            while (p + 2 <= end) {
                int op = b[p] & 0xff;
                if (op == 0 && (b[p + 1] == 1 || b[p + 1] == 2 || b[p + 1] == 3)) break;
                int sid = -1;
                if (op == 0x1a && p + 4 <= end) sid = u16(p + 2);
                else if (op == 0x1b && p + 6 <= end) sid = u32(p + 2);
                if (sid >= 0 && (sid == a || sid == bId || sid == c || sid == dId || sid == e)) return sid;
                p += 2 * OPCODE_WIDTH[op];
            }
            return -1;
        }

        boolean containsString(int ofs, int targetSid) {
            int end = ofs + 16 + 2 * u32(ofs + 12);
            int p = ofs + 16;
            while (p + 2 <= end) {
                int op = b[p] & 0xff;
                if (op == 0 && (b[p + 1] == 1 || b[p + 1] == 2 || b[p + 1] == 3)) break;
                if (op == 0x1a && p + 4 <= end && u16(p + 2) == targetSid) return true;
                if (op == 0x1b && p + 6 <= end && u32(p + 2) == targetSid) return true;
                p += 2 * OPCODE_WIDTH[op];
            }
            return false;
        }

        List<Integer> collectOps(int ofs, int wantedOp) {
            List<Integer> out = new ArrayList<>();
            int end = ofs + 16 + 2 * u32(ofs + 12);
            int p = ofs + 16;
            while (p + 2 <= end) {
                int op = b[p] & 0xff;
                if (op == 0 && (b[p + 1] == 1 || b[p + 1] == 2 || b[p + 1] == 3)) break;
                if (op == wantedOp && p + 4 <= end) out.add(u16(p + 2));
                p += 2 * OPCODE_WIDTH[op];
            }
            return out;
        }

        /** Returns [codeUnitOffset, opcode, argOrTargetCu] for all instructions in a method. */
        List<int[]> walk(int ofs) {
            List<int[]> out = new ArrayList<>();
            int start = ofs + 16;
            int end = start + 2 * u32(ofs + 12);
            int p = start;
            while (p + 2 <= end) {
                int op = b[p] & 0xff;
                if (op == 0 && (b[p + 1] == 1 || b[p + 1] == 2 || b[p + 1] == 3)) break;
                int cu = (p - start) >>> 1;
                int arg = -1;
                if ((op == 0x22 || op == 0x52 || op == 0x62 || op == 0x69 || op == 0x6e || op == 0x71) && p + 4 <= end) {
                    arg = u16(p + 2);
                } else if (op == 0x28) {
                    arg = cu + b[p + 1];
                } else if ((op == 0x29 || op == 0x38 || op == 0x39) && p + 4 <= end) {
                    arg = cu + s16(p + 2);
                } else if (op == 0x2a && p + 6 <= end) {
                    arg = cu + u32(p + 2);
                }
                out.add(new int[]{cu, op, arg});
                p += 2 * OPCODE_WIDTH[op];
            }
            return out;
        }
    }
}
