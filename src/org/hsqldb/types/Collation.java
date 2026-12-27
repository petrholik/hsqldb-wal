/* Copyright (c) 2001-2025, The HSQL Development Group
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *
 * Redistributions of source code must retain the above copyright notice, this
 * list of conditions and the following disclaimer.
 *
 * Redistributions in binary form must reproduce the above copyright notice,
 * this list of conditions and the following disclaimer in the documentation
 * and/or other materials provided with the distribution.
 *
 * Neither the name of the HSQL Development Group nor the names of its
 * contributors may be used to endorse or promote products derived from this
 * software without specific prior written permission.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
 * AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
 * IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE
 * ARE DISCLAIMED. IN NO EVENT SHALL HSQL DEVELOPMENT GROUP, HSQLDB.ORG,
 * OR CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL,
 * EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO,
 * PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES;
 * LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND
 * ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT
 * (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
 * SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */


package org.hsqldb.types;

import java.text.Collator;

import java.util.Locale;

import org.hsqldb.HsqlNameManager;
import org.hsqldb.HsqlNameManager.HsqlName;
import org.hsqldb.SchemaObject;
import org.hsqldb.SqlInvariants;
import org.hsqldb.Tokens;
import org.hsqldb.error.Error;
import org.hsqldb.error.ErrorCode;
import org.hsqldb.error.HsqlException;
import org.hsqldb.lib.HashMap;
import org.hsqldb.lib.Iterator;
import org.hsqldb.lib.OrderedHashSet;
import org.hsqldb.lib.StringUtil;
import org.hsqldb.rights.Grantee;

/**
 * Implementation of collation support for CHAR and VARCHAR data.
 *
 * @author Frand Schoenheit (frank.schoenheit@sun dot com)
 * @author Fred Toussi (fredt@users dot sourceforge.net)
 * @version 2.7.3
 * @since 1.8.0
 */
public class Collation implements SchemaObject {

    public static String defaultCollationName = "SQL_TEXT";
    static String defaultIgnoreCaseCollationName = "SQL_TEXT_UCC";
    public static final HashMap<String, String> nameToJavaName = new HashMap<>(
        101);
    public static final HashMap<String, String> dbNameToJavaName =
        new HashMap<>(
            101);
    public static final HashMap<String, Collation> dbNameToCollation =
        new HashMap<>(
            11);

    static {
        nameToJavaName.put("Afrikaans", "af-ZA");
        nameToJavaName.put("Amharic", "am-ET");
        nameToJavaName.put("Arabic", "ar");
        nameToJavaName.put("Assamese", "as-IN");
        nameToJavaName.put("Azerbaijani_Latin", "az-AZ");
        nameToJavaName.put("Azerbaijani_Cyrillic", "az-AZ");
        nameToJavaName.put("Belarusian", "be-BY");
        nameToJavaName.put("Bulgarian", "bg-BG");
        nameToJavaName.put("Bengali", "bn-IN");
        nameToJavaName.put("Tibetan", "bo-CN");
        nameToJavaName.put("Bosnian", "bs-BA");
        nameToJavaName.put("Catalan", "ca-ES");
        nameToJavaName.put("Czech", "cs-CZ");
        nameToJavaName.put("Welsh", "cy-GB");
        nameToJavaName.put("Danish", "da-DK");
        nameToJavaName.put("German", "de-DE");
        nameToJavaName.put("Greek", "el-GR");
        nameToJavaName.put("Latin1_General", "en-US");
        nameToJavaName.put("English", "en-US");
        nameToJavaName.put("Spanish", "es-ES");
        nameToJavaName.put("Estonian", "et-EE");
        nameToJavaName.put("Basque", "eu");
        nameToJavaName.put("Finnish", "fi-FI");
        nameToJavaName.put("French", "fr-FR");
        nameToJavaName.put("Guarani", "gn-PY");
        nameToJavaName.put("Gujarati", "gu-IN");
        nameToJavaName.put("Hausa", "ha-NG");
        nameToJavaName.put("Hebrew", "he-IL");
        nameToJavaName.put("Hindi", "hi-IN");
        nameToJavaName.put("Croatian", "hr-HR");
        nameToJavaName.put("Hungarian", "hu-HU");
        nameToJavaName.put("Armenian", "hy-AM");
        nameToJavaName.put("Indonesian", "id-ID");
        nameToJavaName.put("Igbo", "ig-NG");
        nameToJavaName.put("Icelandic", "is-IS");
        nameToJavaName.put("Italian", "it-IT");
        nameToJavaName.put("Inuktitut", "iu-CA");
        nameToJavaName.put("Japanese", "ja-JP");
        nameToJavaName.put("Georgian", "ka-GE");
        nameToJavaName.put("Kazakh", "kk-KZ");
        nameToJavaName.put("Khmer", "km-KH");
        nameToJavaName.put("Kannada", "kn-IN");
        nameToJavaName.put("Korean", "ko-KR");
        nameToJavaName.put("Konkani", "kok-IN");
        nameToJavaName.put("Kashmiri", "ks");
        nameToJavaName.put("Kirghiz", "ky-KG");
        nameToJavaName.put("Lao", "lo-LA");
        nameToJavaName.put("Lithuanian", "lt-LT");
        nameToJavaName.put("Latvian", "lv-LV");
        nameToJavaName.put("Maori", "mi-NZ");
        nameToJavaName.put("Macedonian", "mk-MK");
        nameToJavaName.put("Malayalam", "ml-IN");
        nameToJavaName.put("Mongolian", "mn-MN");
        nameToJavaName.put("Manipuri", "mni-IN");
        nameToJavaName.put("Marathi", "mr-IN");
        nameToJavaName.put("Malay", "ms-MY");
        nameToJavaName.put("Maltese", "mt-MT");
        nameToJavaName.put("Burmese", "my-MM");
        nameToJavaName.put("Danish_Norwegian", "nb-NO");
        nameToJavaName.put("Nepali", "ne-NP");
        nameToJavaName.put("Dutch", "nl-NL");
        nameToJavaName.put("Norwegian", "nn-NO");
        nameToJavaName.put("Oriya", "or-IN");
        nameToJavaName.put("Punjabi", "pa-IN");
        nameToJavaName.put("Polish", "pl-PL");
        nameToJavaName.put("Pashto", "ps-AF");
        nameToJavaName.put("Portuguese", "pt-PT");
        nameToJavaName.put("Romanian", "ro-RO");
        nameToJavaName.put("Russian", "ru-RU");
        nameToJavaName.put("Sanskrit", "sa-IN");
        nameToJavaName.put("Sindhi", "sd-IN");
        nameToJavaName.put("Slovak", "sk-SK");
        nameToJavaName.put("Slovenian", "sl-SI");
        nameToJavaName.put("Somali", "so-SO");
        nameToJavaName.put("Albanian", "sq-AL");
        nameToJavaName.put("Serbian_Cyrillic", "sr-RS");
        nameToJavaName.put("Serbian_Latin", "sr-Latn-RS");
        nameToJavaName.put("Swedish", "sv-SE");
        nameToJavaName.put("Swahili", "sw-KE");
        nameToJavaName.put("Tamil", "ta-IN");
        nameToJavaName.put("Telugu", "te-IN");
        nameToJavaName.put("Tajik", "tg-TJ");
        nameToJavaName.put("Thai", "th-TH");
        nameToJavaName.put("Turkmen", "tk-TM");
        nameToJavaName.put("Tswana", "tn-BW");
        nameToJavaName.put("Turkish", "tr-TR");
        nameToJavaName.put("Tatar", "tt-RU");
        nameToJavaName.put("Ukrainian", "uk-UA");
        nameToJavaName.put("Urdu", "ur-PK");
        nameToJavaName.put("Uzbek_Latin", "uz-UZ");
        nameToJavaName.put("Venda", "ve-ZA");
        nameToJavaName.put("Vietnamese", "vi-VN");
        nameToJavaName.put("Yoruba", "yo-NG");
        nameToJavaName.put("Chinese", "zh-CN");
        nameToJavaName.put("Zulu", "zu-ZA");

        //
        Iterator<String> it = nameToJavaName.values().iterator();

        while (it.hasNext()) {
            String javaName = it.next();
            String dbName = javaName.replace('-', '_')
                                    .toUpperCase(Locale.ENGLISH);

            dbNameToJavaName.put(dbName, javaName);
        }

        // names used by the databases of earlier versions
        dbNameToJavaName.put("AZ_CYRILLIC", "az-AZ");
        dbNameToJavaName.put("SR_YU", "sr-RS");
        dbNameToJavaName.put("SH_BA", "sr-Latn-RS");
        dbNameToJavaName.put("VEN_ZA", "ve-ZA");
    }

    static final Collation defaultCollation           = new Collation(true);
    static final Collation defaultIgnoreCaseCollation = new Collation(false);

    static {
        defaultCollation.charset           = Charset.SQL_TEXT;
        defaultIgnoreCaseCollation.charset = Charset.SQL_TEXT;

        dbNameToCollation.put(defaultCollationName, defaultCollation);
        dbNameToCollation.put(
            defaultIgnoreCaseCollationName,
            defaultIgnoreCaseCollation);
    }

    final HsqlName   name;
    private Collator collator;
    private Locale   locale;
    private boolean  isUnicodeSimple;
    private boolean  isUpperCaseCompare;
    private boolean  isFinal;
    private boolean  padSpace = true;

    //
    private Charset  charset;
    private HsqlName sourceName;

    // for the COLLATE clause of an expression
    private Collation   base;
    private boolean     isStrict;
    private Collation[] explicitCollations;

    private Collation(boolean simple) {

        String nameString = simple
                            ? defaultCollationName
                            : defaultIgnoreCaseCollationName;

        locale          = Locale.ENGLISH;
        name = HsqlNameManager.newInfoSchemaObjectName(
            nameString,
            false,
            SchemaObject.COLLATION);
        isUnicodeSimple = simple;
        isFinal         = true;
    }

    private Collation(
            String name,
            Locale locale,
            int strength,
            int decomposition,
            boolean ucc) {

        this.locale = locale;
        collator    = Collator.getInstance(locale);

        if (strength >= 0) {
            collator.setStrength(strength);
        }

        if (decomposition >= 0) {
            collator.setDecomposition(decomposition);
        }

        strength           = collator.getStrength();
        isUnicodeSimple    = false;
        this.name = HsqlNameManager.newInfoSchemaObjectName(
            name,
            true,
            SchemaObject.COLLATION);
        charset            = Charset.SQL_TEXT;
        isUpperCaseCompare = ucc;
        isFinal            = true;
    }

    public Collation(
            HsqlName name,
            Collation source,
            Charset charset,
            Boolean padSpace) {

        this.name            = name;
        this.locale          = source.locale;
        this.collator        = source.collator;
        this.isUnicodeSimple = source.isUnicodeSimple;
        this.isFinal         = true;

        //
        this.charset    = charset;
        this.sourceName = source.name;

        if (padSpace != null) {
            this.padSpace = padSpace.booleanValue();
        }
    }

    /**
     * The collation of a value with a COLLATE clause
     */
    private Collation(Collation base, boolean isStrict) {

        this.name               = base.name;
        this.locale             = base.locale;
        this.collator           = base.collator;
        this.isUnicodeSimple    = base.isUnicodeSimple;
        this.isUpperCaseCompare = base.isUpperCaseCompare;
        this.isFinal            = base.isFinal;
        this.padSpace           = base.padSpace;
        this.charset            = base.charset;
        this.sourceName         = base.sourceName;
        this.base               = base;
        this.isStrict           = isStrict;
    }

    /**
     * Returns the collation for a value with a COLLATE clause. It compares the
     * strings in the same way and has precedence over the collations of
     * columns.
     *
     * @param isStrict if false, two different explicit collations can be used
     *     together, as in the definitions of older versions
     * @return the explicit collation
     */
    public synchronized Collation getExplicitCollation(boolean isStrict) {

        if (explicitCollations == null) {
            explicitCollations = new Collation[] {
                new Collation(this, false), new Collation(this, true)
            };
        }

        return explicitCollations[isStrict
                                  ? 1
                                  : 0];
    }

    /**
     * Returns the collation without the precedence of the COLLATE clause.
     */
    public Collation getImplicitCollation() {
        return base == null
               ? this
               : base;
    }

    public static Collation getDefaultInstance() {
        return defaultCollation;
    }

    public static Collation getDefaultIgnoreCaseInstance() {
        return defaultIgnoreCaseCollation;
    }

    public static Collation newDatabaseInstance() {

        Collation collation = new Collation(true);

        collation.isFinal = false;

        return collation;
    }

    public static Iterator<String> getCollationsIterator() {
        return nameToJavaName.keySet().iterator();
    }

    public static Iterator<String> getLocalesIterator() {
        return nameToJavaName.values().iterator();
    }

    public synchronized static Collation getCollation(String name) {

        Collation collation = dbNameToCollation.get(name);

        if (collation != null) {
            return collation;
        }

        collation = getNewCollation(name);

        dbNameToCollation.put(name, collation);

        return collation;
    }

    public synchronized static Collation getUpperCaseCompareCollation(
            Collation source) {

        if (defaultCollationName.equals(source.name.name)
                || defaultIgnoreCaseCollationName.equals(source.name.name)) {
            return defaultIgnoreCaseCollation;
        }

        if (source.isUpperCaseCompare) {
            return source;
        }

        String name = source.getName().name;

        if (name.contains(" UCC")) {
            return source;
        }

        name = name + " UCC";

        return getCollation(name);
    }

    /**
     * Returns the strength or the decomposition in the name of a collation. A
     * name without such a number is not the name of a language collation.
     */
    private static int getOption(String name, String value, int limit) {

        try {
            int option = Integer.parseInt(value);

            if (option <= limit) {
                return option;
            }
        } catch (NumberFormatException e) {}

        throw Error.error(ErrorCode.X_42501, name);
    }

    private static Collation getNewCollation(String name) {

        int      strength      = -1;
        int      decomposition = -1;
        boolean  ucc           = false;
        String[] parts         = StringUtil.split(name, " ");
        String   dbName        = parts[0];
        int      index         = 1;
        int      limit         = parts.length;

        if (parts.length > index && "UCC".equals(parts[limit - 1])) {
            ucc = true;

            limit--;
        }

        if (index < limit) {
            strength = getOption(name, parts[index], Collator.IDENTICAL);

            index++;
        }

        if (index < limit) {
            decomposition = getOption(
                name,
                parts[index],
                Collator.FULL_DECOMPOSITION);

            index++;
        }

        if (index < limit) {
            throw Error.error(ErrorCode.X_42501, name);
        }

        String javaName = dbNameToJavaName.get(dbName);

        if (javaName == null) {
            javaName = nameToJavaName.get(dbName);

            if (javaName == null) {
                throw Error.error(ErrorCode.X_42501, dbName);
            }
        }

        return new Collation(
            name,
            getLocale(javaName),
            strength,
            decomposition,
            ucc);
    }

    /**
     * The name is language, language-country or language-script-country.
     */
    private static Locale getLocale(String javaName) {

        String[] parts = StringUtil.split(javaName, "-");

        switch (parts.length) {

            case 1 :
                return new Locale(parts[0]);

            case 2 :
                return new Locale(parts[0], parts[1]);

            default :
                return new Locale.Builder().setLanguage(parts[0])
                                           .setScript(parts[1])
                                           .setRegion(parts[2])
                                           .build();
        }
    }

    public void setPadding(boolean padSpace) {

        if (isFinal) {
            throw Error.error(ErrorCode.X_42503);
        }

        this.padSpace = padSpace;
    }

    public void setCollationAsLocale() {

        Locale locale   = Locale.getDefault();
        String language = locale.getDisplayLanguage(Locale.ENGLISH);

        try {
            setCollation(language, false);
        } catch (HsqlException e) {}
    }

    public void setCollation(String newName, boolean padSpace) {

        if (isFinal) {
            throw Error.error(ErrorCode.X_42503, newName);
        }

        Collation newCollation = Collation.getCollation(newName);

        this.name.rename(newCollation.name.name, true);

        this.locale          = newCollation.locale;
        this.collator        = newCollation.collator;
        this.isUnicodeSimple = newCollation.isUnicodeSimple;
        this.padSpace        = padSpace;
    }

    public boolean isPadSpace() {
        return padSpace;
    }

    public boolean isUnicodeSimple() {
        return isUnicodeSimple;
    }

    public boolean isUpperCaseCompare() {
        return isUpperCaseCompare;
    }

    public boolean isCaseSensitive() {

        // add support for case-sensitive language collations
        if (collator == null) {
            return isUnicodeSimple;
        } else {
            return !isUpperCaseCompare;
        }
    }

    /**
     * returns -1, 0 or +1
     */
    public int compare(String a, String b) {

        int i;

        if (collator == null) {
            if (isUnicodeSimple) {
                i = a.compareTo(b);
            } else {
                i = a.compareToIgnoreCase(b);
            }
        } else {
            if (isUpperCaseCompare) {
                i = collator.compare(toUpperCase(a), toUpperCase(b));
            } else {
                i = collator.compare(a, b);
            }
        }

        return (i == 0)
               ? 0
               : (i < 0
                  ? -1
                  : 1);
    }

    /**
     * Returns the collation that compares a string of this collation with a
     * string of the other one. The result does not depend on the order of the
     * two: the collation of a COLLATE clause has precedence over others, any
     * other collation has precedence over SQL_TEXT, and one that ignores the
     * case has precedence over one that does not.
     */
    public Collation getComparisonCollation(Collation other) {

        if (this == other) {
            return this;
        }

        if ((base == null) != (other.base == null)) {
            return base == null
                   ? other
                   : this;
        }

        if (isStrict && other.isStrict && !isSameComparison(other)) {
            throw Error.error(
                ErrorCode.X_42562,
                getCollateSQL() + ", " + other.getCollateSQL());
        }

        if (other.isDefaultCollation()) {
            return this;
        }

        if (isDefaultCollation()) {
            return other;
        }

        if (isCaseSensitive() != other.isCaseSensitive()) {
            return isCaseSensitive()
                   ? other
                   : this;
        }

        if (padSpace != other.padSpace) {
            return padSpace
                   ? other
                   : this;
        }

        return name.name.compareTo(other.name.name) <= 0
               ? this
               : other;
    }

    /**
     * Returns true if all strings are compared in the same way.
     */
    public boolean isSameComparison(Collation other) {

        if (this == other) {
            return true;
        }

        return isUnicodeSimple == other.isUnicodeSimple
               && isUpperCaseCompare == other.isUpperCaseCompare
               && padSpace == other.padSpace
               && (collator == null
                   ? other.collator == null
                   : collator.equals(other.collator)
                     && locale.equals(other.locale));
    }

    public String toUpperCase(String s) {
        return s.toUpperCase(locale);
    }

    public String toLowerCase(String s) {
        return s.toLowerCase(locale);
    }

    /**
     * Compares single characters, as in LIKE. Strings with a different case
     * are converted with foldCase before.
     */
    public boolean isEqualCharacter(char a, char b) {
        return a == b
               || (!isEqualStringOnly()
                   && collator.compare(String.valueOf(a), String.valueOf(b))
                      == 0);
    }

    /**
     * Returns true if only the same characters are equal. A language collation
     * with the strength 0 or 1 ignores some differences.
     */
    public boolean isEqualStringOnly() {
        return collator == null || collator.getStrength() >= Collator.TERTIARY;
    }

    /**
     * Returns true if the strings are ordered by one character after another,
     * so that all strings with the same start follow each other. The language
     * collations have other rules, for example ch is a letter after h in Czech.
     */
    public boolean isOrderedByCharacter() {
        return collator == null;
    }

    /**
     * Returns a string with the same number of characters. If the collation
     * ignores the case, the strings that are equal for this collation are
     * converted to the same string.
     */
    public String foldCase(String s) {

        if (isCaseSensitive()) {
            return s;
        }

        if (collator != null) {
            String upper = toUpperCase(s);

            if (upper.length() == s.length()) {
                return upper;
            }
        }

        char[] chars = s.toCharArray();

        for (int i = 0; i < chars.length; i++) {
            if (collator == null) {

                // same as String.compareToIgnoreCase
                chars[i] = Character.toLowerCase(
                    Character.toUpperCase(chars[i]));
            } else {
                String upper = toUpperCase(String.valueOf(chars[i]));

                if (upper.length() == 1) {
                    chars[i] = upper.charAt(0);
                }
            }
        }

        return String.valueOf(chars);
    }

    /**
     * the SQL_TEXT collation
     */
    public boolean isDefaultCollation() {
        return collator == null && isUnicodeSimple && padSpace;
    }

    /**
     * collation for individual object
     */
    public boolean isObjectCollation() {
        return isFinal;
    }

    public int getType() {
        return SchemaObject.COLLATION;
    }

    public HsqlName getName() {
        return name;
    }

    public HsqlName getSchemaName() {
        return name.schema;
    }

    public HsqlName getCatalogName() {
        return name.schema.schema;
    }

    public Grantee getOwner() {
        return name.schema.owner;
    }

    public OrderedHashSet<HsqlName> getReferences() {

        OrderedHashSet<HsqlName> set = new OrderedHashSet<>();

        if (charset != null) {
            set.add(charset.getName());
        }

        if (sourceName != null) {
            set.add(sourceName);
        }

        return set;
    }

    public String getSQL() {

        StringBuilder sb = new StringBuilder(64);

        sb.append(Tokens.T_CREATE)
          .append(' ')
          .append(Tokens.T_COLLATION)
          .append(' ');

        if (SqlInvariants.INFORMATION_SCHEMA.equals(name.schema.name)) {
            sb.append(name.getStatementName());
        } else {
            sb.append(name.getSchemaQualifiedStatementName());
        }

        sb.append(' ').append(Tokens.T_FOR).append(' ');

        if (SqlInvariants.INFORMATION_SCHEMA.equals(charset.name.schema.name)) {
            sb.append(charset.name.getStatementName());
        } else {
            sb.append(charset.name.getSchemaQualifiedStatementName());
        }

        sb.append(' ')
          .append(Tokens.T_FROM)
          .append(' ');

        if (SqlInvariants.INFORMATION_SCHEMA.equals(sourceName.schema.name)) {
            sb.append(sourceName.statementName);
        } else {
            sb.append(sourceName.getSchemaQualifiedStatementName());
        }

        sb.append(' ');

        if (padSpace) {
            sb.append(Tokens.T_PAD).append(' ').append(Tokens.T_SPACE);
        } else {
            sb.append(Tokens.T_NO).append(' ').append(Tokens.T_PAD);
        }

        return sb.toString();
    }

    public long getChangeTimestamp() {
        return 0;
    }

    public String getCollateSQL() {

        StringBuilder sb = new StringBuilder(64);

        sb.append(Tokens.T_COLLATE).append(' ');

        if (isObjectCollation()) {
            sb.append(getName().getSchemaQualifiedStatementName());
        } else {
            sb.append(getName().statementName);
        }

        return sb.toString();
    }

    public String getDatabaseCollationSQL() {

        StringBuilder sb = new StringBuilder();

        sb.append(Tokens.T_SET).append(' ');
        sb.append(Tokens.T_DATABASE).append(' ');
        sb.append(Tokens.T_COLLATION).append(' ');
        sb.append(getName().statementName);
        sb.append(' ');

        if (padSpace) {
            sb.append(Tokens.T_PAD).append(' ').append(Tokens.T_SPACE);
        } else {
            sb.append(Tokens.T_NO).append(' ').append(Tokens.T_PAD);
        }

        return sb.toString();
    }
}
