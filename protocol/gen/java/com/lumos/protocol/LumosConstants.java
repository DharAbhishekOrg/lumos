/*
 * Lumos - protocol/gen/java / Generated Lumos protocol and policy constants.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-CONST-001, TRS-CONST-002, TRS-CONST-005, TRS-REP-002
 * ADRs: ADR-002, ADR-004
 * Threading: any
 * GENERATED - DO NOT EDIT. Generator: tools/constantsgen
 * Source register: protocol/constants/lumos_constants.json
 * Baseline: TRS v1.1 Sec. 23 / EDP v1.0 Sec. 4 (ADR-004)
 * constants_hash: sha256:8769efcb6a3dd3e671c14faa14f51306358ad332d785293da7ccad751444395c
 */
package com.lumos.protocol;

import java.util.List;

/** Generated Lumos constants. Consume these; never re-declare a value. */
public final class LumosConstants {

    private LumosConstants() {
        throw new AssertionError("no instances");
    }

    /** The one fixed 128-bit Lumos GATT service UUID (ADR-002). */
    public static final String SERVICE_UUID = "E853EB6A-775C-4A49-A6BF-320E6A5CC609";

    /** Binds generated code to the register that produced it (TRS-CONST-005). */
    public static final String CONSTANTS_HASH = "sha256:8769efcb6a3dd3e671c14faa14f51306358ad332d785293da7ccad751444395c";

    /** Register schema version. */
    public static final int SCHEMA_VERSION = 1;

    /** Specification sections this register was derived from. */
    public static final String BASELINE = "TRS v1.1 Sec. 23 / EDP v1.0 Sec. 4 (ADR-004)";

    // Framing

    /** framing.FRAME_FLAGS_RESERVED_MASK.default */
    public static final int FRAME_FLAGS_RESERVED_MASK_DEFAULT = 65520;

    /** framing.FRAME_FLAGS_RESERVED_MASK.overridable */
    public static final boolean FRAME_FLAGS_RESERVED_MASK_OVERRIDABLE = false;

    /** framing.FRAME_FLAG_COMPRESSED.default */
    public static final int FRAME_FLAG_COMPRESSED_DEFAULT = 2;

    /** framing.FRAME_FLAG_COMPRESSED.overridable */
    public static final boolean FRAME_FLAG_COMPRESSED_OVERRIDABLE = false;

    /** framing.FRAME_FLAG_CRITICAL.default */
    public static final int FRAME_FLAG_CRITICAL_DEFAULT = 1;

    /** framing.FRAME_FLAG_CRITICAL.overridable */
    public static final boolean FRAME_FLAG_CRITICAL_OVERRIDABLE = false;

    /** framing.FRAME_FLAG_LOCAL_ONLY.default */
    public static final int FRAME_FLAG_LOCAL_ONLY_DEFAULT = 8;

    /** framing.FRAME_FLAG_LOCAL_ONLY.overridable */
    public static final boolean FRAME_FLAG_LOCAL_ONLY_OVERRIDABLE = false;

    /** framing.FRAME_FLAG_RELAY_ELIGIBLE.default */
    public static final int FRAME_FLAG_RELAY_ELIGIBLE_DEFAULT = 4;

    /** framing.FRAME_FLAG_RELAY_ELIGIBLE.overridable */
    public static final boolean FRAME_FLAG_RELAY_ELIGIBLE_OVERRIDABLE = false;

    /** framing.FRAME_HEADER_LEN_BYTES.default */
    public static final int FRAME_HEADER_LEN_BYTES_DEFAULT = 58;

    /** framing.FRAME_HEADER_LEN_BYTES.overridable */
    public static final boolean FRAME_HEADER_LEN_BYTES_OVERRIDABLE = false;

    /** framing.FRAME_MAGIC.default */
    public static final int FRAME_MAGIC_DEFAULT = 19533;

    /** framing.FRAME_MAGIC.overridable */
    public static final boolean FRAME_MAGIC_OVERRIDABLE = false;

    /** framing.PROTOCOL_VERSION.encoded */
    public static final int PROTOCOL_VERSION_ENCODED = 16;

    /** framing.PROTOCOL_VERSION.major */
    public static final int PROTOCOL_VERSION_MAJOR = 1;

    /** framing.PROTOCOL_VERSION.minor */
    public static final int PROTOCOL_VERSION_MINOR = 0;

    /** framing.PROTOCOL_VERSION.overridable */
    public static final boolean PROTOCOL_VERSION_OVERRIDABLE = false;

    // Crypto protocol

    /** crypto_protocol.ADV_AUTH_TAG_INFO.overridable */
    public static final boolean ADV_AUTH_TAG_INFO_OVERRIDABLE = false;

    /** crypto_protocol.ADV_AUTH_TAG_INFO.value */
    public static final String ADV_AUTH_TAG_INFO_VALUE = "lumos/adv/auth-tag/v1";

    /** crypto_protocol.ADV_EID_KDF_INFO.overridable */
    public static final boolean ADV_EID_KDF_INFO_OVERRIDABLE = false;

    /** crypto_protocol.ADV_EID_KDF_INFO.value */
    public static final String ADV_EID_KDF_INFO_VALUE = "lumos/adv/eid/v1";

    /** crypto_protocol.ADV_KEY_KDF_INFO.overridable */
    public static final boolean ADV_KEY_KDF_INFO_OVERRIDABLE = false;

    /** crypto_protocol.ADV_KEY_KDF_INFO.value */
    public static final String ADV_KEY_KDF_INFO_VALUE = "lumos/adv/k-adv/v1";

    /** crypto_protocol.CHAIN_KEY_SEEDS.message */
    public static final int CHAIN_KEY_SEEDS_MESSAGE = 1;

    /** crypto_protocol.CHAIN_KEY_SEEDS.next */
    public static final int CHAIN_KEY_SEEDS_NEXT = 2;

    /** crypto_protocol.CHAIN_KEY_SEEDS.overridable */
    public static final boolean CHAIN_KEY_SEEDS_OVERRIDABLE = false;

    /** crypto_protocol.CONFIG_SIGNING_INFO.overridable */
    public static final boolean CONFIG_SIGNING_INFO_OVERRIDABLE = false;

    /** crypto_protocol.CONFIG_SIGNING_INFO.value */
    public static final String CONFIG_SIGNING_INFO_VALUE = "lumos/config/signed-package/v1";

    /** crypto_protocol.DEVICE_AUTH_SIGNING_INFO.overridable */
    public static final boolean DEVICE_AUTH_SIGNING_INFO_OVERRIDABLE = false;

    /** crypto_protocol.DEVICE_AUTH_SIGNING_INFO.value */
    public static final String DEVICE_AUTH_SIGNING_INFO_VALUE = "lumos/device-auth/challenge/v1";

    /** crypto_protocol.HELLO_ACK_V1_LAYOUT.auth_sig_len */
    public static final int HELLO_ACK_V1_LAYOUT_AUTH_SIG_LEN = 64;

    /** crypto_protocol.HELLO_ACK_V1_LAYOUT.overridable */
    public static final boolean HELLO_ACK_V1_LAYOUT_OVERRIDABLE = false;

    /** crypto_protocol.HELLO_ACK_V1_LAYOUT.total_len */
    public static final int HELLO_ACK_V1_LAYOUT_TOTAL_LEN = 228;

    /** crypto_protocol.HELLO_ACK_V2_LAYOUT.auth_sig_len */
    public static final int HELLO_ACK_V2_LAYOUT_AUTH_SIG_LEN = 64;

    /** crypto_protocol.HELLO_ACK_V2_LAYOUT.overridable */
    public static final boolean HELLO_ACK_V2_LAYOUT_OVERRIDABLE = false;

    /** crypto_protocol.HELLO_ACK_V2_LAYOUT.total_len */
    public static final int HELLO_ACK_V2_LAYOUT_TOTAL_LEN = 260;

    /** crypto_protocol.HELLO_AUTH_INFO.overridable */
    public static final boolean HELLO_AUTH_INFO_OVERRIDABLE = false;

    /** crypto_protocol.HELLO_AUTH_INFO.value */
    public static final String HELLO_AUTH_INFO_VALUE = "lumos/hello/auth/v1";

    /** crypto_protocol.HELLO_V1_LAYOUT.binding_sig_len */
    public static final int HELLO_V1_LAYOUT_BINDING_SIG_LEN = 64;

    /** crypto_protocol.HELLO_V1_LAYOUT.capability_bits_len */
    public static final int HELLO_V1_LAYOUT_CAPABILITY_BITS_LEN = 2;

    /** crypto_protocol.HELLO_V1_LAYOUT.ed_public_len */
    public static final int HELLO_V1_LAYOUT_ED_PUBLIC_LEN = 32;

    /** crypto_protocol.HELLO_V1_LAYOUT.eid_len */
    public static final int HELLO_V1_LAYOUT_EID_LEN = 12;

    /** crypto_protocol.HELLO_V1_LAYOUT.hello_version_len */
    public static final int HELLO_V1_LAYOUT_HELLO_VERSION_LEN = 1;

    /** crypto_protocol.HELLO_V1_LAYOUT.nonce_len */
    public static final int HELLO_V1_LAYOUT_NONCE_LEN = 16;

    /** crypto_protocol.HELLO_V1_LAYOUT.overridable */
    public static final boolean HELLO_V1_LAYOUT_OVERRIDABLE = false;

    /** crypto_protocol.HELLO_V1_LAYOUT.protocol_version_len */
    public static final int HELLO_V1_LAYOUT_PROTOCOL_VERSION_LEN = 1;

    /** crypto_protocol.HELLO_V1_LAYOUT.total_len */
    public static final int HELLO_V1_LAYOUT_TOTAL_LEN = 164;

    /** crypto_protocol.HELLO_V1_LAYOUT.venue_hint_len */
    public static final int HELLO_V1_LAYOUT_VENUE_HINT_LEN = 4;

    /** crypto_protocol.HELLO_V1_LAYOUT.x_public_len */
    public static final int HELLO_V1_LAYOUT_X_PUBLIC_LEN = 32;

    /** crypto_protocol.HELLO_V2_LAYOUT.binding_sig_len */
    public static final int HELLO_V2_LAYOUT_BINDING_SIG_LEN = 64;

    /** crypto_protocol.HELLO_V2_LAYOUT.capability_bits_len */
    public static final int HELLO_V2_LAYOUT_CAPABILITY_BITS_LEN = 2;

    /** crypto_protocol.HELLO_V2_LAYOUT.ed_public_len */
    public static final int HELLO_V2_LAYOUT_ED_PUBLIC_LEN = 32;

    /** crypto_protocol.HELLO_V2_LAYOUT.eid_len */
    public static final int HELLO_V2_LAYOUT_EID_LEN = 12;

    /** crypto_protocol.HELLO_V2_LAYOUT.eph_public_len */
    public static final int HELLO_V2_LAYOUT_EPH_PUBLIC_LEN = 32;

    /** crypto_protocol.HELLO_V2_LAYOUT.hello_version */
    public static final int HELLO_V2_LAYOUT_HELLO_VERSION = 2;

    /** crypto_protocol.HELLO_V2_LAYOUT.hello_version_len */
    public static final int HELLO_V2_LAYOUT_HELLO_VERSION_LEN = 1;

    /** crypto_protocol.HELLO_V2_LAYOUT.nonce_len */
    public static final int HELLO_V2_LAYOUT_NONCE_LEN = 16;

    /** crypto_protocol.HELLO_V2_LAYOUT.overridable */
    public static final boolean HELLO_V2_LAYOUT_OVERRIDABLE = false;

    /** crypto_protocol.HELLO_V2_LAYOUT.protocol_version_len */
    public static final int HELLO_V2_LAYOUT_PROTOCOL_VERSION_LEN = 1;

    /** crypto_protocol.HELLO_V2_LAYOUT.total_len */
    public static final int HELLO_V2_LAYOUT_TOTAL_LEN = 196;

    /** crypto_protocol.HELLO_V2_LAYOUT.venue_hint_len */
    public static final int HELLO_V2_LAYOUT_VENUE_HINT_LEN = 4;

    /** crypto_protocol.HELLO_V2_LAYOUT.x_public_len */
    public static final int HELLO_V2_LAYOUT_X_PUBLIC_LEN = 32;

    /** crypto_protocol.INTEREST_REQUEST_V1_LAYOUT.overridable */
    public static final boolean INTEREST_REQUEST_V1_LAYOUT_OVERRIDABLE = false;

    /** crypto_protocol.INTEREST_REQUEST_V1_LAYOUT.preview_len_len */
    public static final int INTEREST_REQUEST_V1_LAYOUT_PREVIEW_LEN_LEN = 2;

    /** crypto_protocol.INTEREST_REQUEST_V1_LAYOUT.version */
    public static final int INTEREST_REQUEST_V1_LAYOUT_VERSION = 1;

    /** crypto_protocol.INTEREST_REQUEST_V1_LAYOUT.version_len */
    public static final int INTEREST_REQUEST_V1_LAYOUT_VERSION_LEN = 1;

    /** crypto_protocol.INTEREST_RESPONSE_V1_LAYOUT.overridable */
    public static final boolean INTEREST_RESPONSE_V1_LAYOUT_OVERRIDABLE = false;

    /** crypto_protocol.INTEREST_RESPONSE_V1_LAYOUT.verdict_accept */
    public static final int INTEREST_RESPONSE_V1_LAYOUT_VERDICT_ACCEPT = 1;

    /** crypto_protocol.INTEREST_RESPONSE_V1_LAYOUT.verdict_len */
    public static final int INTEREST_RESPONSE_V1_LAYOUT_VERDICT_LEN = 1;

    /** crypto_protocol.INTEREST_RESPONSE_V1_LAYOUT.verdict_unmatch */
    public static final int INTEREST_RESPONSE_V1_LAYOUT_VERDICT_UNMATCH = 2;

    /** crypto_protocol.INTEREST_RESPONSE_V1_LAYOUT.version */
    public static final int INTEREST_RESPONSE_V1_LAYOUT_VERSION = 1;

    /** crypto_protocol.INTEREST_RESPONSE_V1_LAYOUT.version_len */
    public static final int INTEREST_RESPONSE_V1_LAYOUT_VERSION_LEN = 1;

    /** crypto_protocol.LINK_AEAD_NONCE_LAYOUT.overridable */
    public static final boolean LINK_AEAD_NONCE_LAYOUT_OVERRIDABLE = false;

    /** crypto_protocol.LINK_AEAD_NONCE_LAYOUT.sequence_len */
    public static final int LINK_AEAD_NONCE_LAYOUT_SEQUENCE_LEN = 4;

    /** crypto_protocol.LINK_AEAD_NONCE_LAYOUT.total_len */
    public static final int LINK_AEAD_NONCE_LAYOUT_TOTAL_LEN = 12;

    /** crypto_protocol.LINK_AEAD_NONCE_LAYOUT.zero_prefix_len */
    public static final int LINK_AEAD_NONCE_LAYOUT_ZERO_PREFIX_LEN = 8;

    /** crypto_protocol.LINK_KEY_KDF_INFO.overridable */
    public static final boolean LINK_KEY_KDF_INFO_OVERRIDABLE = false;

    /** crypto_protocol.LINK_KEY_KDF_INFO.value */
    public static final String LINK_KEY_KDF_INFO_VALUE = "lumos/link/key/v1";

    /** crypto_protocol.LINK_TRANSCRIPT_INFO.overridable */
    public static final boolean LINK_TRANSCRIPT_INFO_OVERRIDABLE = false;

    /** crypto_protocol.LINK_TRANSCRIPT_INFO.value */
    public static final String LINK_TRANSCRIPT_INFO_VALUE = "lumos/link/transcript/v1";

    /** crypto_protocol.MATCH_ID_KDF_INFO.overridable */
    public static final boolean MATCH_ID_KDF_INFO_OVERRIDABLE = false;

    /** crypto_protocol.MATCH_ID_KDF_INFO.value */
    public static final String MATCH_ID_KDF_INFO_VALUE = "lumos/match-id/v1";

    /** crypto_protocol.MATCH_ID_LEN.default */
    public static final int MATCH_ID_LEN_DEFAULT = 16;

    /** crypto_protocol.MATCH_ID_LEN.overridable */
    public static final boolean MATCH_ID_LEN_OVERRIDABLE = false;

    /** crypto_protocol.MATCH_TOKEN_COLORS.hex */
    public static final List<String> MATCH_TOKEN_COLORS_HEX = List.of("#FF6F61", "#FFB300", "#43A047", "#00897B", "#1E88E5", "#8E24AA", "#D81B60", "#546E7A");

    /** crypto_protocol.MATCH_TOKEN_COLORS.names */
    public static final List<String> MATCH_TOKEN_COLORS_NAMES = List.of("coral", "amber", "leaf", "teal", "sky", "violet", "rose", "slate");

    /** crypto_protocol.MATCH_TOKEN_COLORS.overridable */
    public static final boolean MATCH_TOKEN_COLORS_OVERRIDABLE = false;

    /** crypto_protocol.MATCH_TOKEN_KDF_INFO.overridable */
    public static final boolean MATCH_TOKEN_KDF_INFO_OVERRIDABLE = false;

    /** crypto_protocol.MATCH_TOKEN_KDF_INFO.value */
    public static final String MATCH_TOKEN_KDF_INFO_VALUE = "lumos/match-token/v1";

    /** crypto_protocol.MEDIA_OBJECT_KEY_INFO.overridable */
    public static final boolean MEDIA_OBJECT_KEY_INFO_OVERRIDABLE = false;

    /** crypto_protocol.MEDIA_OBJECT_KEY_INFO.value */
    public static final String MEDIA_OBJECT_KEY_INFO_VALUE = "lumos/media/object-key/v1";

    /** crypto_protocol.MEDIA_OBJECT_KEY_WRAP_INFO.overridable */
    public static final boolean MEDIA_OBJECT_KEY_WRAP_INFO_OVERRIDABLE = false;

    /** crypto_protocol.MEDIA_OBJECT_KEY_WRAP_INFO.value */
    public static final String MEDIA_OBJECT_KEY_WRAP_INFO_VALUE = "lumos/media/object-key-wrap/v1";

    /** crypto_protocol.PEER_ID_KDF_INFO.overridable */
    public static final boolean PEER_ID_KDF_INFO_OVERRIDABLE = false;

    /** crypto_protocol.PEER_ID_KDF_INFO.value */
    public static final String PEER_ID_KDF_INFO_VALUE = "lumos/peer-id/v1";

    /** crypto_protocol.PEER_ID_LEN.default */
    public static final int PEER_ID_LEN_DEFAULT = 16;

    /** crypto_protocol.PEER_ID_LEN.overridable */
    public static final boolean PEER_ID_LEN_OVERRIDABLE = false;

    /** crypto_protocol.RATCHET_HEADER_LAYOUT.dh_len */
    public static final int RATCHET_HEADER_LAYOUT_DH_LEN = 32;

    /** crypto_protocol.RATCHET_HEADER_LAYOUT.n_len */
    public static final int RATCHET_HEADER_LAYOUT_N_LEN = 4;

    /** crypto_protocol.RATCHET_HEADER_LAYOUT.overridable */
    public static final boolean RATCHET_HEADER_LAYOUT_OVERRIDABLE = false;

    /** crypto_protocol.RATCHET_HEADER_LAYOUT.pn_len */
    public static final int RATCHET_HEADER_LAYOUT_PN_LEN = 4;

    /** crypto_protocol.RATCHET_HEADER_LAYOUT.total_len */
    public static final int RATCHET_HEADER_LAYOUT_TOTAL_LEN = 40;

    /** crypto_protocol.RATCHET_MESSAGE_KDF_INFO.overridable */
    public static final boolean RATCHET_MESSAGE_KDF_INFO_OVERRIDABLE = false;

    /** crypto_protocol.RATCHET_MESSAGE_KDF_INFO.value */
    public static final String RATCHET_MESSAGE_KDF_INFO_VALUE = "lumos/ratchet/msg/v1";

    /** crypto_protocol.RATCHET_ROOT_KDF_INFO.overridable */
    public static final boolean RATCHET_ROOT_KDF_INFO_OVERRIDABLE = false;

    /** crypto_protocol.RATCHET_ROOT_KDF_INFO.value */
    public static final String RATCHET_ROOT_KDF_INFO_VALUE = "lumos/ratchet/root/v1";

    /** crypto_protocol.RECOVERY_ARGON2ID.iterations */
    public static final int RECOVERY_ARGON2ID_ITERATIONS = 3;

    /** crypto_protocol.RECOVERY_ARGON2ID.iterations_max */
    public static final int RECOVERY_ARGON2ID_ITERATIONS_MAX = 10;

    /** crypto_protocol.RECOVERY_ARGON2ID.iterations_min */
    public static final int RECOVERY_ARGON2ID_ITERATIONS_MIN = 2;

    /** crypto_protocol.RECOVERY_ARGON2ID.key_bytes */
    public static final int RECOVERY_ARGON2ID_KEY_BYTES = 32;

    /** crypto_protocol.RECOVERY_ARGON2ID.memory_kib */
    public static final int RECOVERY_ARGON2ID_MEMORY_KIB = 65536;

    /** crypto_protocol.RECOVERY_ARGON2ID.memory_kib_max */
    public static final int RECOVERY_ARGON2ID_MEMORY_KIB_MAX = 262144;

    /** crypto_protocol.RECOVERY_ARGON2ID.memory_kib_min */
    public static final int RECOVERY_ARGON2ID_MEMORY_KIB_MIN = 32768;

    /** crypto_protocol.RECOVERY_ARGON2ID.overridable */
    public static final boolean RECOVERY_ARGON2ID_OVERRIDABLE = false;

    /** crypto_protocol.RECOVERY_ARGON2ID.parallelism */
    public static final int RECOVERY_ARGON2ID_PARALLELISM = 1;

    /** crypto_protocol.RECOVERY_ARGON2ID.salt_bytes */
    public static final int RECOVERY_ARGON2ID_SALT_BYTES = 16;

    /** crypto_protocol.SAFETY_CODE_TAG_BYTES.default */
    public static final int SAFETY_CODE_TAG_BYTES_DEFAULT = 16;

    /** crypto_protocol.SAFETY_CODE_TAG_BYTES.overridable */
    public static final boolean SAFETY_CODE_TAG_BYTES_OVERRIDABLE = false;

    /** crypto_protocol.SAFETY_CODE_TAG_INFO.overridable */
    public static final boolean SAFETY_CODE_TAG_INFO_OVERRIDABLE = false;

    /** crypto_protocol.SAFETY_CODE_TAG_INFO.value */
    public static final String SAFETY_CODE_TAG_INFO_VALUE = "lumos/safety-code/v1";

    /** crypto_protocol.SAFETY_NUMBER_EMOJI_ALPHABET.glyphs */
    public static final List<String> SAFETY_NUMBER_EMOJI_ALPHABET_GLYPHS = List.of("\uD83D\uDC36", "\uD83D\uDC31", "\uD83D\uDC34", "\uD83D\uDC2E", "\uD83D\uDC37", "\uD83D\uDC38", "\uD83D\uDC35", "\uD83D\uDC14", "\uD83D\uDC27", "\uD83D\uDC22", "\uD83D\uDC1D", "\uD83E\uDD8B", "\uD83D\uDC19", "\uD83D\uDC2C", "\uD83D\uDC18", "\uD83D\uDC0A", "\uD83C\uDF4E", "\uD83C\uDF4C", "\uD83C\uDF47", "\uD83C\uDF53", "\uD83C\uDF49", "\uD83C\uDF4D", "\uD83C\uDF3D", "\uD83C\uDF44", "\uD83C\uDF5E", "\uD83C\uDF55", "\uD83C\uDF82", "\uD83C\uDF69", "\u2615", "\uD83C\uDF66", "\uD83C\uDF35", "\uD83C\uDF32", "\uD83C\uDF3B", "\uD83C\uDF39", "\uD83C\uDF41", "\u2B50", "\uD83C\uDF08", "\uD83D\uDD25", "\uD83D\uDCA7", "\u26A1", "\uD83D\uDD11", "\uD83D\uDD12", "\uD83C\uDF88", "\uD83C\uDF81", "\u26BD", "\uD83C\uDFB8", "\uD83C\uDFBA", "\uD83C\uDFAF", "\uD83D\uDE80", "\u2693", "\uD83D\uDEB2", "\uD83D\uDE82", "\u23F0", "\uD83D\uDCA1", "\uD83D\uDD14", "\uD83C\uDFA7", "\uD83D\uDCF7", "\uD83D\uDD2D", "\uD83C\uDFA8", "\uD83C\uDFAA", "\uD83D\uDC99", "\uD83C\uDFB5", "\uD83C\uDFC6", "\uD83D\uDC51");

    /** crypto_protocol.SAFETY_NUMBER_EMOJI_ALPHABET.overridable */
    public static final boolean SAFETY_NUMBER_EMOJI_ALPHABET_OVERRIDABLE = false;

    /** crypto_protocol.SAFETY_NUMBER_ITERATIONS.default */
    public static final int SAFETY_NUMBER_ITERATIONS_DEFAULT = 5200;

    /** crypto_protocol.SAFETY_NUMBER_ITERATIONS.overridable */
    public static final boolean SAFETY_NUMBER_ITERATIONS_OVERRIDABLE = false;

    /** crypto_protocol.SAFETY_NUMBER_KDF_INFO.overridable */
    public static final boolean SAFETY_NUMBER_KDF_INFO_OVERRIDABLE = false;

    /** crypto_protocol.SAFETY_NUMBER_KDF_INFO.value */
    public static final String SAFETY_NUMBER_KDF_INFO_VALUE = "lumos/safety-number/v1";

    /** crypto_protocol.VOUCHER_SIGNING_INFO.overridable */
    public static final boolean VOUCHER_SIGNING_INFO_OVERRIDABLE = false;

    /** crypto_protocol.VOUCHER_SIGNING_INFO.value */
    public static final String VOUCHER_SIGNING_INFO_VALUE = "lumos/voucher/token/v1";

    /** crypto_protocol.X3DH_F_PREFIX.fill_byte */
    public static final int X3DH_F_PREFIX_FILL_BYTE = 255;

    /** crypto_protocol.X3DH_F_PREFIX.len */
    public static final int X3DH_F_PREFIX_LEN = 32;

    /** crypto_protocol.X3DH_F_PREFIX.overridable */
    public static final boolean X3DH_F_PREFIX_OVERRIDABLE = false;

    /** crypto_protocol.X3DH_IDENTITY_BINDING_INFO.overridable */
    public static final boolean X3DH_IDENTITY_BINDING_INFO_OVERRIDABLE = false;

    /** crypto_protocol.X3DH_IDENTITY_BINDING_INFO.value */
    public static final String X3DH_IDENTITY_BINDING_INFO_VALUE = "lumos/x3dh/identity-dh-binding/v1";

    /** crypto_protocol.X3DH_KDF_INFO.overridable */
    public static final boolean X3DH_KDF_INFO_OVERRIDABLE = false;

    /** crypto_protocol.X3DH_KDF_INFO.value */
    public static final String X3DH_KDF_INFO_VALUE = "lumos/x3dh/v1";

    /** crypto_protocol.X3DH_OPK_ID_NONE.default */
    public static final long X3DH_OPK_ID_NONE_DEFAULT = 4294967295L;

    /** crypto_protocol.X3DH_OPK_ID_NONE.overridable */
    public static final boolean X3DH_OPK_ID_NONE_OVERRIDABLE = false;

    /** crypto_protocol.X3DH_PREKEY_SIGNING_INFO.overridable */
    public static final boolean X3DH_PREKEY_SIGNING_INFO_OVERRIDABLE = false;

    /** crypto_protocol.X3DH_PREKEY_SIGNING_INFO.value */
    public static final String X3DH_PREKEY_SIGNING_INFO_VALUE = "lumos/x3dh/signed-prekey/v1";

    /** crypto_protocol.X3DH_TRANSCRIPT_INFO.overridable */
    public static final boolean X3DH_TRANSCRIPT_INFO_OVERRIDABLE = false;

    /** crypto_protocol.X3DH_TRANSCRIPT_INFO.value */
    public static final String X3DH_TRANSCRIPT_INFO_VALUE = "lumos/x3dh/transcript/v1";

    // Identity discovery

    /** identity_discovery.ADV_AUTH_TAG_LEN.default */
    public static final int ADV_AUTH_TAG_LEN_DEFAULT = 4;

    /** identity_discovery.ADV_AUTH_TAG_LEN.overridable */
    public static final boolean ADV_AUTH_TAG_LEN_OVERRIDABLE = false;

    /** identity_discovery.ADV_V1_LAYOUT.auth_tag_len */
    public static final int ADV_V1_LAYOUT_AUTH_TAG_LEN = 4;

    /** identity_discovery.ADV_V1_LAYOUT.eid_len */
    public static final int ADV_V1_LAYOUT_EID_LEN = 12;

    /** identity_discovery.ADV_V1_LAYOUT.mode_flags_len */
    public static final int ADV_V1_LAYOUT_MODE_FLAGS_LEN = 1;

    /** identity_discovery.ADV_V1_LAYOUT.overridable */
    public static final boolean ADV_V1_LAYOUT_OVERRIDABLE = false;

    /** identity_discovery.ADV_V1_LAYOUT.total_len */
    public static final int ADV_V1_LAYOUT_TOTAL_LEN = 18;

    /** identity_discovery.ADV_V1_LAYOUT.version_len */
    public static final int ADV_V1_LAYOUT_VERSION_LEN = 1;

    /** identity_discovery.ADV_V1_SCAN_RESPONSE_LAYOUT.capability_bits_len */
    public static final int ADV_V1_SCAN_RESPONSE_LAYOUT_CAPABILITY_BITS_LEN = 2;

    /** identity_discovery.ADV_V1_SCAN_RESPONSE_LAYOUT.overridable */
    public static final boolean ADV_V1_SCAN_RESPONSE_LAYOUT_OVERRIDABLE = false;

    /** identity_discovery.ADV_V1_SCAN_RESPONSE_LAYOUT.total_len */
    public static final int ADV_V1_SCAN_RESPONSE_LAYOUT_TOTAL_LEN = 6;

    /** identity_discovery.ADV_V1_SCAN_RESPONSE_LAYOUT.venue_hint_len */
    public static final int ADV_V1_SCAN_RESPONSE_LAYOUT_VENUE_HINT_LEN = 4;

    /** identity_discovery.EID_ROTATION_SEC.default */
    public static final int EID_ROTATION_SEC_DEFAULT = 600;

    /** identity_discovery.EID_ROTATION_SEC.max */
    public static final int EID_ROTATION_SEC_MAX = 900;

    /** identity_discovery.EID_ROTATION_SEC.min */
    public static final int EID_ROTATION_SEC_MIN = 300;

    /** identity_discovery.EID_ROTATION_SEC.overridable */
    public static final boolean EID_ROTATION_SEC_OVERRIDABLE = true;

    /** identity_discovery.GATT_LINK_IN_CHAR_UUID.overridable */
    public static final boolean GATT_LINK_IN_CHAR_UUID_OVERRIDABLE = false;

    /** identity_discovery.GATT_LINK_IN_CHAR_UUID.value */
    public static final String GATT_LINK_IN_CHAR_UUID_VALUE = "3F8886C9-0258-4A09-B2C6-75461BE6D3C3";

    /** identity_discovery.GATT_LINK_OUT_CHAR_UUID.overridable */
    public static final boolean GATT_LINK_OUT_CHAR_UUID_OVERRIDABLE = false;

    /** identity_discovery.GATT_LINK_OUT_CHAR_UUID.value */
    public static final String GATT_LINK_OUT_CHAR_UUID_VALUE = "9076B088-D799-41D4-8786-B403D3B309AD";

    /** identity_discovery.HELLO_HANDSHAKE_TIMEOUT_SEC.default */
    public static final int HELLO_HANDSHAKE_TIMEOUT_SEC_DEFAULT = 10;

    /** identity_discovery.HELLO_HANDSHAKE_TIMEOUT_SEC.max */
    public static final int HELLO_HANDSHAKE_TIMEOUT_SEC_MAX = 30;

    /** identity_discovery.HELLO_HANDSHAKE_TIMEOUT_SEC.min */
    public static final int HELLO_HANDSHAKE_TIMEOUT_SEC_MIN = 5;

    /** identity_discovery.HELLO_HANDSHAKE_TIMEOUT_SEC.overridable */
    public static final boolean HELLO_HANDSHAKE_TIMEOUT_SEC_OVERRIDABLE = true;

    /** identity_discovery.INTEREST_COOLDOWN_SEC.default */
    public static final int INTEREST_COOLDOWN_SEC_DEFAULT = 900;

    /** identity_discovery.INTEREST_COOLDOWN_SEC.max */
    public static final int INTEREST_COOLDOWN_SEC_MAX = 3600;

    /** identity_discovery.INTEREST_COOLDOWN_SEC.min */
    public static final int INTEREST_COOLDOWN_SEC_MIN = 60;

    /** identity_discovery.INTEREST_COOLDOWN_SEC.overridable */
    public static final boolean INTEREST_COOLDOWN_SEC_OVERRIDABLE = true;

    /** identity_discovery.INTEREST_RATE_LIMIT_PER_HOUR.default */
    public static final int INTEREST_RATE_LIMIT_PER_HOUR_DEFAULT = 20;

    /** identity_discovery.INTEREST_RATE_LIMIT_PER_HOUR.max */
    public static final int INTEREST_RATE_LIMIT_PER_HOUR_MAX = 60;

    /** identity_discovery.INTEREST_RATE_LIMIT_PER_HOUR.min */
    public static final int INTEREST_RATE_LIMIT_PER_HOUR_MIN = 5;

    /** identity_discovery.INTEREST_RATE_LIMIT_PER_HOUR.overridable */
    public static final boolean INTEREST_RATE_LIMIT_PER_HOUR_OVERRIDABLE = true;

    /** identity_discovery.MAX_CONCURRENT_GATT_LINKS.default */
    public static final int MAX_CONCURRENT_GATT_LINKS_DEFAULT = 4;

    /** identity_discovery.MAX_CONCURRENT_GATT_LINKS.max */
    public static final int MAX_CONCURRENT_GATT_LINKS_MAX = 7;

    /** identity_discovery.MAX_CONCURRENT_GATT_LINKS.min */
    public static final int MAX_CONCURRENT_GATT_LINKS_MIN = 2;

    /** identity_discovery.MAX_CONCURRENT_GATT_LINKS.overridable */
    public static final boolean MAX_CONCURRENT_GATT_LINKS_OVERRIDABLE = true;

    /** identity_discovery.NEARBY_SYNTHETIC_LOAD_TARGET.default */
    public static final int NEARBY_SYNTHETIC_LOAD_TARGET_DEFAULT = 100;

    /** identity_discovery.NEARBY_SYNTHETIC_LOAD_TARGET.overridable */
    public static final boolean NEARBY_SYNTHETIC_LOAD_TARGET_OVERRIDABLE = false;

    /** identity_discovery.NEARBY_SYNTHETIC_LOAD_TARGET.test_only */
    public static final boolean NEARBY_SYNTHETIC_LOAD_TARGET_TEST_ONLY = true;

    /** identity_discovery.PRESENCE_AGEOUT_SEC.default */
    public static final int PRESENCE_AGEOUT_SEC_DEFAULT = 90;

    /** identity_discovery.PRESENCE_AGEOUT_SEC.max */
    public static final int PRESENCE_AGEOUT_SEC_MAX = 300;

    /** identity_discovery.PRESENCE_AGEOUT_SEC.min */
    public static final int PRESENCE_AGEOUT_SEC_MIN = 30;

    /** identity_discovery.PRESENCE_AGEOUT_SEC.overridable */
    public static final boolean PRESENCE_AGEOUT_SEC_OVERRIDABLE = true;

    /** identity_discovery.RESCAN_LADDER.calibrated */
    public static final boolean RESCAN_LADDER_CALIBRATED = true;

    /** identity_discovery.RESCAN_LADDER.max_steps */
    public static final int RESCAN_LADDER_MAX_STEPS = 3;

    /** identity_discovery.RESCAN_LADDER.max_steps_max */
    public static final int RESCAN_LADDER_MAX_STEPS_MAX = 5;

    /** identity_discovery.RESCAN_LADDER.max_steps_min */
    public static final int RESCAN_LADDER_MAX_STEPS_MIN = 1;

    /** identity_discovery.RESCAN_LADDER.overridable */
    public static final boolean RESCAN_LADDER_OVERRIDABLE = true;

    /** identity_discovery.RESCAN_LADDER.step_pct */
    public static final int RESCAN_LADDER_STEP_PCT = 50;

    /** identity_discovery.RESCAN_LADDER.step_pct_max */
    public static final int RESCAN_LADDER_STEP_PCT_MAX = 100;

    /** identity_discovery.RESCAN_LADDER.step_pct_min */
    public static final int RESCAN_LADDER_STEP_PCT_MIN = 25;

    /** identity_discovery.RESCAN_LADDER.trigger_empty_cycles */
    public static final int RESCAN_LADDER_TRIGGER_EMPTY_CYCLES = 2;

    /** identity_discovery.RESCAN_LADDER.trigger_empty_cycles_max */
    public static final int RESCAN_LADDER_TRIGGER_EMPTY_CYCLES_MAX = 4;

    /** identity_discovery.RESCAN_LADDER.trigger_empty_cycles_min */
    public static final int RESCAN_LADDER_TRIGGER_EMPTY_CYCLES_MIN = 1;

    /** identity_discovery.RSSI_BANDS_DBM.calibrated */
    public static final boolean RSSI_BANDS_DBM_CALIBRATED = true;

    /** identity_discovery.RSSI_BANDS_DBM.nearby_gte */
    public static final int RSSI_BANDS_DBM_NEARBY_GTE = -75;

    /** identity_discovery.RSSI_BANDS_DBM.nearby_gte_max */
    public static final int RSSI_BANDS_DBM_NEARBY_GTE_MAX = -65;

    /** identity_discovery.RSSI_BANDS_DBM.nearby_gte_min */
    public static final int RSSI_BANDS_DBM_NEARBY_GTE_MIN = -85;

    /** identity_discovery.RSSI_BANDS_DBM.overridable */
    public static final boolean RSSI_BANDS_DBM_OVERRIDABLE = true;

    /** identity_discovery.RSSI_BANDS_DBM.very_close_gte */
    public static final int RSSI_BANDS_DBM_VERY_CLOSE_GTE = -55;

    /** identity_discovery.RSSI_BANDS_DBM.very_close_gte_max */
    public static final int RSSI_BANDS_DBM_VERY_CLOSE_GTE_MAX = -45;

    /** identity_discovery.RSSI_BANDS_DBM.very_close_gte_min */
    public static final int RSSI_BANDS_DBM_VERY_CLOSE_GTE_MIN = -60;

    /** identity_discovery.SCAN_WINDOW_FG_MS.calibrated */
    public static final boolean SCAN_WINDOW_FG_MS_CALIBRATED = true;

    /** identity_discovery.SCAN_WINDOW_FG_MS.duty_max_pct */
    public static final int SCAN_WINDOW_FG_MS_DUTY_MAX_PCT = 60;

    /** identity_discovery.SCAN_WINDOW_FG_MS.duty_min_pct */
    public static final int SCAN_WINDOW_FG_MS_DUTY_MIN_PCT = 20;

    /** identity_discovery.SCAN_WINDOW_FG_MS.off */
    public static final int SCAN_WINDOW_FG_MS_OFF = 6000;

    /** identity_discovery.SCAN_WINDOW_FG_MS.on */
    public static final int SCAN_WINDOW_FG_MS_ON = 4000;

    /** identity_discovery.SCAN_WINDOW_FG_MS.overridable */
    public static final boolean SCAN_WINDOW_FG_MS_OVERRIDABLE = true;

    /** identity_discovery.SCAN_WINDOW_VENUE_MS.calibrated */
    public static final boolean SCAN_WINDOW_VENUE_MS_CALIBRATED = true;

    /** identity_discovery.SCAN_WINDOW_VENUE_MS.duty_max_pct */
    public static final int SCAN_WINDOW_VENUE_MS_DUTY_MAX_PCT = 70;

    /** identity_discovery.SCAN_WINDOW_VENUE_MS.off */
    public static final int SCAN_WINDOW_VENUE_MS_OFF = 4000;

    /** identity_discovery.SCAN_WINDOW_VENUE_MS.on */
    public static final int SCAN_WINDOW_VENUE_MS_ON = 6000;

    /** identity_discovery.SCAN_WINDOW_VENUE_MS.overridable */
    public static final boolean SCAN_WINDOW_VENUE_MS_OVERRIDABLE = true;

    // Sessions remote text

    /** sessions_remote_text.CLOCK_SKEW_TOLERANCE_SEC.default */
    public static final int CLOCK_SKEW_TOLERANCE_SEC_DEFAULT = 300;

    /** sessions_remote_text.CLOCK_SKEW_TOLERANCE_SEC.overridable */
    public static final boolean CLOCK_SKEW_TOLERANCE_SEC_OVERRIDABLE = false;

    /** sessions_remote_text.DEDUP_CACHE.days */
    public static final int DEDUP_CACHE_DAYS = 7;

    /** sessions_remote_text.DEDUP_CACHE.days_max */
    public static final int DEDUP_CACHE_DAYS_MAX = 30;

    /** sessions_remote_text.DEDUP_CACHE.days_min */
    public static final int DEDUP_CACHE_DAYS_MIN = 3;

    /** sessions_remote_text.DEDUP_CACHE.ids */
    public static final int DEDUP_CACHE_IDS = 10000;

    /** sessions_remote_text.DEDUP_CACHE.ids_max */
    public static final int DEDUP_CACHE_IDS_MAX = 50000;

    /** sessions_remote_text.DEDUP_CACHE.ids_min */
    public static final int DEDUP_CACHE_IDS_MIN = 5000;

    /** sessions_remote_text.DEDUP_CACHE.overridable */
    public static final boolean DEDUP_CACHE_OVERRIDABLE = true;

    /** sessions_remote_text.DEVICE_AUTH_CHALLENGE_TTL_SEC.default */
    public static final int DEVICE_AUTH_CHALLENGE_TTL_SEC_DEFAULT = 120;

    /** sessions_remote_text.DEVICE_AUTH_CHALLENGE_TTL_SEC.overridable */
    public static final boolean DEVICE_AUTH_CHALLENGE_TTL_SEC_OVERRIDABLE = false;

    /** sessions_remote_text.MAX_SKIP_PER_CHAIN.default */
    public static final int MAX_SKIP_PER_CHAIN_DEFAULT = 512;

    /** sessions_remote_text.MAX_SKIP_PER_CHAIN.overridable */
    public static final boolean MAX_SKIP_PER_CHAIN_OVERRIDABLE = false;

    /** sessions_remote_text.MESSAGE_ID_LEN_BYTES.default */
    public static final int MESSAGE_ID_LEN_BYTES_DEFAULT = 16;

    /** sessions_remote_text.MESSAGE_ID_LEN_BYTES.overridable */
    public static final boolean MESSAGE_ID_LEN_BYTES_OVERRIDABLE = false;

    /** sessions_remote_text.ONE_TIME_PREKEYS_UPLOADED.default */
    public static final int ONE_TIME_PREKEYS_UPLOADED_DEFAULT = 100;

    /** sessions_remote_text.ONE_TIME_PREKEYS_UPLOADED.max */
    public static final int ONE_TIME_PREKEYS_UPLOADED_MAX = 200;

    /** sessions_remote_text.ONE_TIME_PREKEYS_UPLOADED.min */
    public static final int ONE_TIME_PREKEYS_UPLOADED_MIN = 50;

    /** sessions_remote_text.ONE_TIME_PREKEYS_UPLOADED.overridable */
    public static final boolean ONE_TIME_PREKEYS_UPLOADED_OVERRIDABLE = true;

    /** sessions_remote_text.PREKEY_REPLENISH_THRESHOLD.default */
    public static final int PREKEY_REPLENISH_THRESHOLD_DEFAULT = 20;

    /** sessions_remote_text.PREKEY_REPLENISH_THRESHOLD.max */
    public static final int PREKEY_REPLENISH_THRESHOLD_MAX = 50;

    /** sessions_remote_text.PREKEY_REPLENISH_THRESHOLD.min */
    public static final int PREKEY_REPLENISH_THRESHOLD_MIN = 10;

    /** sessions_remote_text.PREKEY_REPLENISH_THRESHOLD.overridable */
    public static final boolean PREKEY_REPLENISH_THRESHOLD_OVERRIDABLE = true;

    /** sessions_remote_text.RECEIPT_IDS_PER_ENVELOPE.default */
    public static final int RECEIPT_IDS_PER_ENVELOPE_DEFAULT = 32;

    /** sessions_remote_text.RECEIPT_IDS_PER_ENVELOPE.max */
    public static final int RECEIPT_IDS_PER_ENVELOPE_MAX = 64;

    /** sessions_remote_text.RECEIPT_IDS_PER_ENVELOPE.min */
    public static final int RECEIPT_IDS_PER_ENVELOPE_MIN = 1;

    /** sessions_remote_text.RECEIPT_IDS_PER_ENVELOPE.overridable */
    public static final boolean RECEIPT_IDS_PER_ENVELOPE_OVERRIDABLE = false;

    /** sessions_remote_text.RELAY_ENVELOPE_TTL_DAYS.default */
    public static final int RELAY_ENVELOPE_TTL_DAYS_DEFAULT = 30;

    /** sessions_remote_text.RELAY_ENVELOPE_TTL_DAYS.max */
    public static final int RELAY_ENVELOPE_TTL_DAYS_MAX = 45;

    /** sessions_remote_text.RELAY_ENVELOPE_TTL_DAYS.min */
    public static final int RELAY_ENVELOPE_TTL_DAYS_MIN = 1;

    /** sessions_remote_text.RELAY_ENVELOPE_TTL_DAYS.overridable */
    public static final boolean RELAY_ENVELOPE_TTL_DAYS_OVERRIDABLE = true;

    /** sessions_remote_text.RELAY_MAILBOX_QUOTA.bytes */
    public static final int RELAY_MAILBOX_QUOTA_BYTES = 8388608;

    /** sessions_remote_text.RELAY_MAILBOX_QUOTA.bytes_max */
    public static final int RELAY_MAILBOX_QUOTA_BYTES_MAX = 33554432;

    /** sessions_remote_text.RELAY_MAILBOX_QUOTA.bytes_min */
    public static final int RELAY_MAILBOX_QUOTA_BYTES_MIN = 2097152;

    /** sessions_remote_text.RELAY_MAILBOX_QUOTA.envelopes */
    public static final int RELAY_MAILBOX_QUOTA_ENVELOPES = 1000;

    /** sessions_remote_text.RELAY_MAILBOX_QUOTA.envelopes_max */
    public static final int RELAY_MAILBOX_QUOTA_ENVELOPES_MAX = 5000;

    /** sessions_remote_text.RELAY_MAILBOX_QUOTA.envelopes_min */
    public static final int RELAY_MAILBOX_QUOTA_ENVELOPES_MIN = 200;

    /** sessions_remote_text.RELAY_MAILBOX_QUOTA.overridable */
    public static final boolean RELAY_MAILBOX_QUOTA_OVERRIDABLE = true;

    /** sessions_remote_text.RELAY_SEND_RATE_PER_MIN.default */
    public static final int RELAY_SEND_RATE_PER_MIN_DEFAULT = 120;

    /** sessions_remote_text.RELAY_SEND_RATE_PER_MIN.max */
    public static final int RELAY_SEND_RATE_PER_MIN_MAX = 600;

    /** sessions_remote_text.RELAY_SEND_RATE_PER_MIN.min */
    public static final int RELAY_SEND_RATE_PER_MIN_MIN = 30;

    /** sessions_remote_text.RELAY_SEND_RATE_PER_MIN.overridable */
    public static final boolean RELAY_SEND_RATE_PER_MIN_OVERRIDABLE = true;

    /** sessions_remote_text.RELAY_TEXT_ENVELOPE_MAX_BYTES.default */
    public static final int RELAY_TEXT_ENVELOPE_MAX_BYTES_DEFAULT = 32768;

    /** sessions_remote_text.RELAY_TEXT_ENVELOPE_MAX_BYTES.max */
    public static final int RELAY_TEXT_ENVELOPE_MAX_BYTES_MAX = 65536;

    /** sessions_remote_text.RELAY_TEXT_ENVELOPE_MAX_BYTES.min */
    public static final int RELAY_TEXT_ENVELOPE_MAX_BYTES_MIN = 8192;

    /** sessions_remote_text.RELAY_TEXT_ENVELOPE_MAX_BYTES.overridable */
    public static final boolean RELAY_TEXT_ENVELOPE_MAX_BYTES_OVERRIDABLE = true;

    /** sessions_remote_text.SAFETY_NUMBER_FORMAT.digits */
    public static final int SAFETY_NUMBER_FORMAT_DIGITS = 60;

    /** sessions_remote_text.SAFETY_NUMBER_FORMAT.emoji_alphabet_size */
    public static final int SAFETY_NUMBER_FORMAT_EMOJI_ALPHABET_SIZE = 64;

    /** sessions_remote_text.SAFETY_NUMBER_FORMAT.emoji_count */
    public static final int SAFETY_NUMBER_FORMAT_EMOJI_COUNT = 6;

    /** sessions_remote_text.SAFETY_NUMBER_FORMAT.overridable */
    public static final boolean SAFETY_NUMBER_FORMAT_OVERRIDABLE = false;

    /** sessions_remote_text.SESSION_ID_LEN_BYTES.default */
    public static final int SESSION_ID_LEN_BYTES_DEFAULT = 16;

    /** sessions_remote_text.SESSION_ID_LEN_BYTES.overridable */
    public static final boolean SESSION_ID_LEN_BYTES_OVERRIDABLE = false;

    /** sessions_remote_text.SIGNED_PREKEY_ROTATION_DAYS.default */
    public static final int SIGNED_PREKEY_ROTATION_DAYS_DEFAULT = 7;

    /** sessions_remote_text.SIGNED_PREKEY_ROTATION_DAYS.max */
    public static final int SIGNED_PREKEY_ROTATION_DAYS_MAX = 30;

    /** sessions_remote_text.SIGNED_PREKEY_ROTATION_DAYS.min */
    public static final int SIGNED_PREKEY_ROTATION_DAYS_MIN = 3;

    /** sessions_remote_text.SIGNED_PREKEY_ROTATION_DAYS.overridable */
    public static final boolean SIGNED_PREKEY_ROTATION_DAYS_OVERRIDABLE = true;

    /** sessions_remote_text.SKIPPED_KEYS_PER_SESSION_CAP.default */
    public static final int SKIPPED_KEYS_PER_SESSION_CAP_DEFAULT = 2000;

    /** sessions_remote_text.SKIPPED_KEYS_PER_SESSION_CAP.overridable */
    public static final boolean SKIPPED_KEYS_PER_SESSION_CAP_OVERRIDABLE = false;

    /** sessions_remote_text.SKIPPED_KEY_TTL_DAYS.default */
    public static final int SKIPPED_KEY_TTL_DAYS_DEFAULT = 30;

    /** sessions_remote_text.SKIPPED_KEY_TTL_DAYS.max */
    public static final int SKIPPED_KEY_TTL_DAYS_MAX = 45;

    /** sessions_remote_text.SKIPPED_KEY_TTL_DAYS.min */
    public static final int SKIPPED_KEY_TTL_DAYS_MIN = 7;

    /** sessions_remote_text.SKIPPED_KEY_TTL_DAYS.overridable */
    public static final boolean SKIPPED_KEY_TTL_DAYS_OVERRIDABLE = true;

    // Mesh store forward

    /** mesh_store_forward.MESH_ACK_KDF_INFO.overridable */
    public static final boolean MESH_ACK_KDF_INFO_OVERRIDABLE = false;

    /** mesh_store_forward.MESH_ACK_KDF_INFO.value */
    public static final String MESH_ACK_KDF_INFO_VALUE = "lumos mesh ack v1";

    /** mesh_store_forward.MESH_CLOCK_SKEW_SEC.default */
    public static final int MESH_CLOCK_SKEW_SEC_DEFAULT = 120;

    /** mesh_store_forward.MESH_CLOCK_SKEW_SEC.max */
    public static final int MESH_CLOCK_SKEW_SEC_MAX = 300;

    /** mesh_store_forward.MESH_CLOCK_SKEW_SEC.min */
    public static final int MESH_CLOCK_SKEW_SEC_MIN = 30;

    /** mesh_store_forward.MESH_CLOCK_SKEW_SEC.overridable */
    public static final boolean MESH_CLOCK_SKEW_SEC_OVERRIDABLE = true;

    /** mesh_store_forward.MESH_FRAME_TTL_SEC.default */
    public static final int MESH_FRAME_TTL_SEC_DEFAULT = 300;

    /** mesh_store_forward.MESH_FRAME_TTL_SEC.max */
    public static final int MESH_FRAME_TTL_SEC_MAX = 900;

    /** mesh_store_forward.MESH_FRAME_TTL_SEC.min */
    public static final int MESH_FRAME_TTL_SEC_MIN = 60;

    /** mesh_store_forward.MESH_FRAME_TTL_SEC.overridable */
    public static final boolean MESH_FRAME_TTL_SEC_OVERRIDABLE = true;

    /** mesh_store_forward.MESH_HOP_ABSOLUTE_CEILING.default */
    public static final int MESH_HOP_ABSOLUTE_CEILING_DEFAULT = 5;

    /** mesh_store_forward.MESH_HOP_ABSOLUTE_CEILING.overridable */
    public static final boolean MESH_HOP_ABSOLUTE_CEILING_OVERRIDABLE = false;

    /** mesh_store_forward.MESH_HOP_DEFAULT.default */
    public static final int MESH_HOP_DEFAULT_DEFAULT = 3;

    /** mesh_store_forward.MESH_HOP_DEFAULT.max */
    public static final int MESH_HOP_DEFAULT_MAX = 5;

    /** mesh_store_forward.MESH_HOP_DEFAULT.min */
    public static final int MESH_HOP_DEFAULT_MIN = 1;

    /** mesh_store_forward.MESH_HOP_DEFAULT.overridable */
    public static final boolean MESH_HOP_DEFAULT_OVERRIDABLE = true;

    /** mesh_store_forward.MESH_RELAY_CONSTRAINED_PCT.default */
    public static final int MESH_RELAY_CONSTRAINED_PCT_DEFAULT = 50;

    /** mesh_store_forward.MESH_RELAY_CONSTRAINED_PCT.max */
    public static final int MESH_RELAY_CONSTRAINED_PCT_MAX = 100;

    /** mesh_store_forward.MESH_RELAY_CONSTRAINED_PCT.min */
    public static final int MESH_RELAY_CONSTRAINED_PCT_MIN = 10;

    /** mesh_store_forward.MESH_RELAY_CONSTRAINED_PCT.overridable */
    public static final boolean MESH_RELAY_CONSTRAINED_PCT_OVERRIDABLE = true;

    /** mesh_store_forward.MESH_RELAY_LAYOUT.inner_offset */
    public static final int MESH_RELAY_LAYOUT_INNER_OFFSET = 0;

    /** mesh_store_forward.MESH_RELAY_LAYOUT.overridable */
    public static final boolean MESH_RELAY_LAYOUT_OVERRIDABLE = false;

    /** mesh_store_forward.MESH_RELAY_NEIGHBOUR_TABLE.default */
    public static final int MESH_RELAY_NEIGHBOUR_TABLE_DEFAULT = 64;

    /** mesh_store_forward.MESH_RELAY_NEIGHBOUR_TABLE.max */
    public static final int MESH_RELAY_NEIGHBOUR_TABLE_MAX = 256;

    /** mesh_store_forward.MESH_RELAY_NEIGHBOUR_TABLE.min */
    public static final int MESH_RELAY_NEIGHBOUR_TABLE_MIN = 16;

    /** mesh_store_forward.MESH_RELAY_NEIGHBOUR_TABLE.overridable */
    public static final boolean MESH_RELAY_NEIGHBOUR_TABLE_OVERRIDABLE = true;

    /** mesh_store_forward.MESH_RELAY_PER_NEIGHBOUR_PER_WINDOW.default */
    public static final int MESH_RELAY_PER_NEIGHBOUR_PER_WINDOW_DEFAULT = 20;

    /** mesh_store_forward.MESH_RELAY_PER_NEIGHBOUR_PER_WINDOW.max */
    public static final int MESH_RELAY_PER_NEIGHBOUR_PER_WINDOW_MAX = 120;

    /** mesh_store_forward.MESH_RELAY_PER_NEIGHBOUR_PER_WINDOW.min */
    public static final int MESH_RELAY_PER_NEIGHBOUR_PER_WINDOW_MIN = 5;

    /** mesh_store_forward.MESH_RELAY_PER_NEIGHBOUR_PER_WINDOW.overridable */
    public static final boolean MESH_RELAY_PER_NEIGHBOUR_PER_WINDOW_OVERRIDABLE = true;

    /** mesh_store_forward.MESH_RELAY_TOTAL_PER_WINDOW.default */
    public static final int MESH_RELAY_TOTAL_PER_WINDOW_DEFAULT = 100;

    /** mesh_store_forward.MESH_RELAY_TOTAL_PER_WINDOW.max */
    public static final int MESH_RELAY_TOTAL_PER_WINDOW_MAX = 600;

    /** mesh_store_forward.MESH_RELAY_TOTAL_PER_WINDOW.min */
    public static final int MESH_RELAY_TOTAL_PER_WINDOW_MIN = 20;

    /** mesh_store_forward.MESH_RELAY_TOTAL_PER_WINDOW.overridable */
    public static final boolean MESH_RELAY_TOTAL_PER_WINDOW_OVERRIDABLE = true;

    /** mesh_store_forward.MESH_RELAY_WINDOW_SEC.default */
    public static final int MESH_RELAY_WINDOW_SEC_DEFAULT = 60;

    /** mesh_store_forward.MESH_RELAY_WINDOW_SEC.overridable */
    public static final boolean MESH_RELAY_WINDOW_SEC_OVERRIDABLE = false;

    /** mesh_store_forward.MESH_TAG_EPOCH_SEC.default */
    public static final int MESH_TAG_EPOCH_SEC_DEFAULT = 3600;

    /** mesh_store_forward.MESH_TAG_EPOCH_SEC.overridable */
    public static final boolean MESH_TAG_EPOCH_SEC_OVERRIDABLE = false;

    /** mesh_store_forward.MESH_TAG_KDF_INFO.overridable */
    public static final boolean MESH_TAG_KDF_INFO_OVERRIDABLE = false;

    /** mesh_store_forward.MESH_TAG_KDF_INFO.value */
    public static final String MESH_TAG_KDF_INFO_VALUE = "lumos mesh tag v1";

    /** mesh_store_forward.STORE_FORWARD_LAYOUT.ack_message_id_len */
    public static final int STORE_FORWARD_LAYOUT_ACK_MESSAGE_ID_LEN = 16;

    /** mesh_store_forward.STORE_FORWARD_LAYOUT.ack_secret_len */
    public static final int STORE_FORWARD_LAYOUT_ACK_SECRET_LEN = 32;

    /** mesh_store_forward.STORE_FORWARD_LAYOUT.ack_total_len */
    public static final int STORE_FORWARD_LAYOUT_ACK_TOTAL_LEN = 49;

    /** mesh_store_forward.STORE_FORWARD_LAYOUT.commitment_len */
    public static final int STORE_FORWARD_LAYOUT_COMMITMENT_LEN = 32;

    /** mesh_store_forward.STORE_FORWARD_LAYOUT.kind_ack */
    public static final int STORE_FORWARD_LAYOUT_KIND_ACK = 2;

    /** mesh_store_forward.STORE_FORWARD_LAYOUT.kind_hold */
    public static final int STORE_FORWARD_LAYOUT_KIND_HOLD = 1;

    /** mesh_store_forward.STORE_FORWARD_LAYOUT.kind_len */
    public static final int STORE_FORWARD_LAYOUT_KIND_LEN = 1;

    /** mesh_store_forward.STORE_FORWARD_LAYOUT.overridable */
    public static final boolean STORE_FORWARD_LAYOUT_OVERRIDABLE = false;

    /** mesh_store_forward.STORE_FORWARD_QUOTA.bytes */
    public static final int STORE_FORWARD_QUOTA_BYTES = 2097152;

    /** mesh_store_forward.STORE_FORWARD_QUOTA.bytes_max */
    public static final int STORE_FORWARD_QUOTA_BYTES_MAX = 8388608;

    /** mesh_store_forward.STORE_FORWARD_QUOTA.bytes_min */
    public static final int STORE_FORWARD_QUOTA_BYTES_MIN = 524288;

    /** mesh_store_forward.STORE_FORWARD_QUOTA.envelopes */
    public static final int STORE_FORWARD_QUOTA_ENVELOPES = 50;

    /** mesh_store_forward.STORE_FORWARD_QUOTA.envelopes_max */
    public static final int STORE_FORWARD_QUOTA_ENVELOPES_MAX = 200;

    /** mesh_store_forward.STORE_FORWARD_QUOTA.envelopes_min */
    public static final int STORE_FORWARD_QUOTA_ENVELOPES_MIN = 10;

    /** mesh_store_forward.STORE_FORWARD_QUOTA.overridable */
    public static final boolean STORE_FORWARD_QUOTA_OVERRIDABLE = true;

    /** mesh_store_forward.STORE_FORWARD_TAGS_MAX.default */
    public static final int STORE_FORWARD_TAGS_MAX_DEFAULT = 32;

    /** mesh_store_forward.STORE_FORWARD_TAGS_MAX.max */
    public static final int STORE_FORWARD_TAGS_MAX_MAX = 128;

    /** mesh_store_forward.STORE_FORWARD_TAGS_MAX.min */
    public static final int STORE_FORWARD_TAGS_MAX_MIN = 8;

    /** mesh_store_forward.STORE_FORWARD_TAGS_MAX.overridable */
    public static final boolean STORE_FORWARD_TAGS_MAX_OVERRIDABLE = true;

    /** mesh_store_forward.STORE_FORWARD_TTL_SEC.default */
    public static final int STORE_FORWARD_TTL_SEC_DEFAULT = 1800;

    /** mesh_store_forward.STORE_FORWARD_TTL_SEC.max */
    public static final int STORE_FORWARD_TTL_SEC_MAX = 7200;

    /** mesh_store_forward.STORE_FORWARD_TTL_SEC.min */
    public static final int STORE_FORWARD_TTL_SEC_MIN = 300;

    /** mesh_store_forward.STORE_FORWARD_TTL_SEC.overridable */
    public static final boolean STORE_FORWARD_TTL_SEC_OVERRIDABLE = true;

    // Transport

    /** transport.BLE_CHUNK_PAYLOAD.floor */
    public static final int BLE_CHUNK_PAYLOAD_FLOOR = 20;

    /** transport.BLE_CHUNK_PAYLOAD.overridable */
    public static final boolean BLE_CHUNK_PAYLOAD_OVERRIDABLE = false;

    /** transport.BLE_CHUNK_PAYLOAD.rule */
    public static final String BLE_CHUNK_PAYLOAD_RULE = "negotiated_mtu_minus_7_floor_20";

    /** transport.BLE_CHUNK_PAYLOAD.subtract */
    public static final int BLE_CHUNK_PAYLOAD_SUBTRACT = 7;

    /** transport.BLE_TARGET_ATT_MTU.default */
    public static final int BLE_TARGET_ATT_MTU_DEFAULT = 251;

    /** transport.BLE_TARGET_ATT_MTU.max */
    public static final int BLE_TARGET_ATT_MTU_MAX = 517;

    /** transport.BLE_TARGET_ATT_MTU.min */
    public static final int BLE_TARGET_ATT_MTU_MIN = 23;

    /** transport.BLE_TARGET_ATT_MTU.overridable */
    public static final boolean BLE_TARGET_ATT_MTU_OVERRIDABLE = false;

    /** transport.CIRCUIT_BREAKER.half_open_after_sec */
    public static final int CIRCUIT_BREAKER_HALF_OPEN_AFTER_SEC = 30;

    /** transport.CIRCUIT_BREAKER.open_after_fails */
    public static final int CIRCUIT_BREAKER_OPEN_AFTER_FAILS = 3;

    /** transport.CIRCUIT_BREAKER.overridable */
    public static final boolean CIRCUIT_BREAKER_OVERRIDABLE = false;

    /** transport.FAST_PATH_HEALTH_TEST.overridable */
    public static final boolean FAST_PATH_HEALTH_TEST_OVERRIDABLE = true;

    /** transport.FAST_PATH_HEALTH_TEST.probe_timeout_ms */
    public static final int FAST_PATH_HEALTH_TEST_PROBE_TIMEOUT_MS = 2000;

    /** transport.FAST_PATH_HEALTH_TEST.probe_timeout_ms_max */
    public static final int FAST_PATH_HEALTH_TEST_PROBE_TIMEOUT_MS_MAX = 5000;

    /** transport.FAST_PATH_HEALTH_TEST.probe_timeout_ms_min */
    public static final int FAST_PATH_HEALTH_TEST_PROBE_TIMEOUT_MS_MIN = 1000;

    /** transport.FAST_PATH_HEALTH_TEST.required_successes */
    public static final int FAST_PATH_HEALTH_TEST_REQUIRED_SUCCESSES = 2;

    /** transport.FAST_PATH_HEALTH_TEST.required_successes_max */
    public static final int FAST_PATH_HEALTH_TEST_REQUIRED_SUCCESSES_MAX = 5;

    /** transport.FAST_PATH_HEALTH_TEST.required_successes_min */
    public static final int FAST_PATH_HEALTH_TEST_REQUIRED_SUCCESSES_MIN = 1;

    /** transport.FRAG_FLAGS_RESERVED_MASK.default */
    public static final int FRAG_FLAGS_RESERVED_MASK_DEFAULT = 252;

    /** transport.FRAG_FLAGS_RESERVED_MASK.overridable */
    public static final boolean FRAG_FLAGS_RESERVED_MASK_OVERRIDABLE = false;

    /** transport.FRAG_FLAG_FIRST.default */
    public static final int FRAG_FLAG_FIRST_DEFAULT = 1;

    /** transport.FRAG_FLAG_FIRST.overridable */
    public static final boolean FRAG_FLAG_FIRST_OVERRIDABLE = false;

    /** transport.FRAG_FLAG_LAST.default */
    public static final int FRAG_FLAG_LAST_DEFAULT = 2;

    /** transport.FRAG_FLAG_LAST.overridable */
    public static final boolean FRAG_FLAG_LAST_OVERRIDABLE = false;

    /** transport.FRAG_HEADER_LEN.default */
    public static final int FRAG_HEADER_LEN_DEFAULT = 4;

    /** transport.FRAG_HEADER_LEN.overridable */
    public static final boolean FRAG_HEADER_LEN_OVERRIDABLE = false;

    /** transport.FRAG_MAX_FRAGMENTS.default */
    public static final int FRAG_MAX_FRAGMENTS_DEFAULT = 65536;

    /** transport.FRAG_MAX_FRAGMENTS.overridable */
    public static final boolean FRAG_MAX_FRAGMENTS_OVERRIDABLE = false;

    /** transport.FRAG_REASSEMBLY_MAX_BYTES.default */
    public static final int FRAG_REASSEMBLY_MAX_BYTES_DEFAULT = 2097210;

    /** transport.FRAG_REASSEMBLY_MAX_BYTES.overridable */
    public static final boolean FRAG_REASSEMBLY_MAX_BYTES_OVERRIDABLE = false;

    /** transport.FRAG_TOTAL_PREFIX_LEN.default */
    public static final int FRAG_TOTAL_PREFIX_LEN_DEFAULT = 4;

    /** transport.FRAG_TOTAL_PREFIX_LEN.overridable */
    public static final boolean FRAG_TOTAL_PREFIX_LEN_OVERRIDABLE = false;

    /** transport.LAN_CHUNK_PAYLOAD_BYTES.default */
    public static final int LAN_CHUNK_PAYLOAD_BYTES_DEFAULT = 65536;

    /** transport.LAN_CHUNK_PAYLOAD_BYTES.overridable */
    public static final boolean LAN_CHUNK_PAYLOAD_BYTES_OVERRIDABLE = false;

    /** transport.LAN_INSTANCE_NAME_BYTES.default */
    public static final int LAN_INSTANCE_NAME_BYTES_DEFAULT = 16;

    /** transport.LAN_INSTANCE_NAME_BYTES.overridable */
    public static final boolean LAN_INSTANCE_NAME_BYTES_OVERRIDABLE = false;

    /** transport.LAN_SERVICE_TYPE.overridable */
    public static final boolean LAN_SERVICE_TYPE_OVERRIDABLE = false;

    /** transport.LAN_SERVICE_TYPE.value */
    public static final String LAN_SERVICE_TYPE_VALUE = "_lumos._tcp";

    /** transport.PATH_ATTEMPT_TIMEOUT_MS.ble */
    public static final int PATH_ATTEMPT_TIMEOUT_MS_BLE = 10000;

    /** transport.PATH_ATTEMPT_TIMEOUT_MS.ble_max */
    public static final int PATH_ATTEMPT_TIMEOUT_MS_BLE_MAX = 30000;

    /** transport.PATH_ATTEMPT_TIMEOUT_MS.ble_min */
    public static final int PATH_ATTEMPT_TIMEOUT_MS_BLE_MIN = 3000;

    /** transport.PATH_ATTEMPT_TIMEOUT_MS.fast_local */
    public static final int PATH_ATTEMPT_TIMEOUT_MS_FAST_LOCAL = 5000;

    /** transport.PATH_ATTEMPT_TIMEOUT_MS.fast_local_max */
    public static final int PATH_ATTEMPT_TIMEOUT_MS_FAST_LOCAL_MAX = 15000;

    /** transport.PATH_ATTEMPT_TIMEOUT_MS.fast_local_min */
    public static final int PATH_ATTEMPT_TIMEOUT_MS_FAST_LOCAL_MIN = 2000;

    /** transport.PATH_ATTEMPT_TIMEOUT_MS.overridable */
    public static final boolean PATH_ATTEMPT_TIMEOUT_MS_OVERRIDABLE = true;

    /** transport.PATH_ATTEMPT_TIMEOUT_MS.relay */
    public static final int PATH_ATTEMPT_TIMEOUT_MS_RELAY = 15000;

    /** transport.PATH_ATTEMPT_TIMEOUT_MS.relay_max */
    public static final int PATH_ATTEMPT_TIMEOUT_MS_RELAY_MAX = 60000;

    /** transport.PATH_ATTEMPT_TIMEOUT_MS.relay_min */
    public static final int PATH_ATTEMPT_TIMEOUT_MS_RELAY_MIN = 5000;

    /** transport.QR_BOOTSTRAP_MAX_BYTES.default */
    public static final int QR_BOOTSTRAP_MAX_BYTES_DEFAULT = 1228;

    /** transport.QR_BOOTSTRAP_MAX_BYTES.overridable */
    public static final boolean QR_BOOTSTRAP_MAX_BYTES_OVERRIDABLE = false;

    /** transport.QR_BOOTSTRAP_TTL_SEC.default */
    public static final int QR_BOOTSTRAP_TTL_SEC_DEFAULT = 180;

    /** transport.QR_BOOTSTRAP_TTL_SEC.max */
    public static final int QR_BOOTSTRAP_TTL_SEC_MAX = 600;

    /** transport.QR_BOOTSTRAP_TTL_SEC.min */
    public static final int QR_BOOTSTRAP_TTL_SEC_MIN = 60;

    /** transport.QR_BOOTSTRAP_TTL_SEC.overridable */
    public static final boolean QR_BOOTSTRAP_TTL_SEC_OVERRIDABLE = true;

    /** transport.QR_TOKEN_BYTES.default */
    public static final int QR_TOKEN_BYTES_DEFAULT = 16;

    /** transport.QR_TOKEN_BYTES.overridable */
    public static final boolean QR_TOKEN_BYTES_OVERRIDABLE = false;

    /** transport.REASSEMBLY_TIMEOUT_SEC.ble */
    public static final int REASSEMBLY_TIMEOUT_SEC_BLE = 120;

    /** transport.REASSEMBLY_TIMEOUT_SEC.ble_max */
    public static final int REASSEMBLY_TIMEOUT_SEC_BLE_MAX = 300;

    /** transport.REASSEMBLY_TIMEOUT_SEC.ble_min */
    public static final int REASSEMBLY_TIMEOUT_SEC_BLE_MIN = 60;

    /** transport.REASSEMBLY_TIMEOUT_SEC.lan */
    public static final int REASSEMBLY_TIMEOUT_SEC_LAN = 30;

    /** transport.REASSEMBLY_TIMEOUT_SEC.lan_max */
    public static final int REASSEMBLY_TIMEOUT_SEC_LAN_MAX = 120;

    /** transport.REASSEMBLY_TIMEOUT_SEC.lan_min */
    public static final int REASSEMBLY_TIMEOUT_SEC_LAN_MIN = 15;

    /** transport.REASSEMBLY_TIMEOUT_SEC.overridable */
    public static final boolean REASSEMBLY_TIMEOUT_SEC_OVERRIDABLE = true;

    /** transport.RETRY_BACKOFF.base_ms */
    public static final int RETRY_BACKOFF_BASE_MS = 1000;

    /** transport.RETRY_BACKOFF.cap_ms */
    public static final int RETRY_BACKOFF_CAP_MS = 60000;

    /** transport.RETRY_BACKOFF.factor */
    public static final int RETRY_BACKOFF_FACTOR = 2;

    /** transport.RETRY_BACKOFF.jitter */
    public static final boolean RETRY_BACKOFF_JITTER = true;

    /** transport.RETRY_BACKOFF.overridable */
    public static final boolean RETRY_BACKOFF_OVERRIDABLE = false;

    /** transport.RETRY_BUDGET_PER_PATH.default */
    public static final int RETRY_BUDGET_PER_PATH_DEFAULT = 5;

    /** transport.RETRY_BUDGET_PER_PATH.max */
    public static final int RETRY_BUDGET_PER_PATH_MAX = 8;

    /** transport.RETRY_BUDGET_PER_PATH.min */
    public static final int RETRY_BUDGET_PER_PATH_MIN = 3;

    /** transport.RETRY_BUDGET_PER_PATH.overridable */
    public static final boolean RETRY_BUDGET_PER_PATH_OVERRIDABLE = true;

    // Media

    /** media.FILE_MAX_MB.default */
    public static final int FILE_MAX_MB_DEFAULT = 25;

    /** media.FILE_MAX_MB.max */
    public static final int FILE_MAX_MB_MAX = 100;

    /** media.FILE_MAX_MB.min */
    public static final int FILE_MAX_MB_MIN = 5;

    /** media.FILE_MAX_MB.overridable */
    public static final boolean FILE_MAX_MB_OVERRIDABLE = true;

    /** media.FULL_IMAGE_MAX_MB.default */
    public static final int FULL_IMAGE_MAX_MB_DEFAULT = 2;

    /** media.FULL_IMAGE_MAX_MB.max */
    public static final int FULL_IMAGE_MAX_MB_MAX = 10;

    /** media.FULL_IMAGE_MAX_MB.min */
    public static final int FULL_IMAGE_MAX_MB_MIN = 1;

    /** media.FULL_IMAGE_MAX_MB.overridable */
    public static final boolean FULL_IMAGE_MAX_MB_OVERRIDABLE = true;

    /** media.MEDIA_CACHE_QUOTA_MB.default */
    public static final int MEDIA_CACHE_QUOTA_MB_DEFAULT = 512;

    /** media.MEDIA_CACHE_QUOTA_MB.max */
    public static final int MEDIA_CACHE_QUOTA_MB_MAX = 2048;

    /** media.MEDIA_CACHE_QUOTA_MB.min */
    public static final int MEDIA_CACHE_QUOTA_MB_MIN = 128;

    /** media.MEDIA_CACHE_QUOTA_MB.overridable */
    public static final boolean MEDIA_CACHE_QUOTA_MB_OVERRIDABLE = true;

    /** media.MEDIA_CACHE_QUOTA_MB.ttl_days */
    public static final int MEDIA_CACHE_QUOTA_MB_TTL_DAYS = 30;

    /** media.MEDIA_CACHE_QUOTA_MB.ttl_days_max */
    public static final int MEDIA_CACHE_QUOTA_MB_TTL_DAYS_MAX = 90;

    /** media.MEDIA_CACHE_QUOTA_MB.ttl_days_min */
    public static final int MEDIA_CACHE_QUOTA_MB_TTL_DAYS_MIN = 7;

    /** media.PREVIEW_MAX_KB.default */
    public static final int PREVIEW_MAX_KB_DEFAULT = 64;

    /** media.PREVIEW_MAX_KB.max */
    public static final int PREVIEW_MAX_KB_MAX = 128;

    /** media.PREVIEW_MAX_KB.min */
    public static final int PREVIEW_MAX_KB_MIN = 32;

    /** media.PREVIEW_MAX_KB.overridable */
    public static final boolean PREVIEW_MAX_KB_OVERRIDABLE = true;

    /** media.THUMBNAIL_MAX_KB.default */
    public static final int THUMBNAIL_MAX_KB_DEFAULT = 12;

    /** media.THUMBNAIL_MAX_KB.max */
    public static final int THUMBNAIL_MAX_KB_MAX = 16;

    /** media.THUMBNAIL_MAX_KB.min */
    public static final int THUMBNAIL_MAX_KB_MIN = 8;

    /** media.THUMBNAIL_MAX_KB.overridable */
    public static final boolean THUMBNAIL_MAX_KB_OVERRIDABLE = true;

    /** media.VOICE_NOTE.bitrate_kbps */
    public static final List<Integer> VOICE_NOTE_BITRATE_KBPS = List.of(24, 32);

    /** media.VOICE_NOTE.codec */
    public static final String VOICE_NOTE_CODEC = "AAC-LC mono M4A";

    /** media.VOICE_NOTE.max_kb */
    public static final int VOICE_NOTE_MAX_KB = 600;

    /** media.VOICE_NOTE.max_sec */
    public static final int VOICE_NOTE_MAX_SEC = 120;

    /** media.VOICE_NOTE.overridable */
    public static final boolean VOICE_NOTE_OVERRIDABLE = true;

    /** media.VOICE_NOTE.sample_rate_hz */
    public static final int VOICE_NOTE_SAMPLE_RATE_HZ = 24000;

    /** media.VOICE_NOTE.sec_max */
    public static final int VOICE_NOTE_SEC_MAX = 180;

    /** media.VOICE_NOTE.sec_min */
    public static final int VOICE_NOTE_SEC_MIN = 30;

    // Config venue ops

    /** config_venue_ops.CONFIG_PACKAGE_MAX_KB.default */
    public static final int CONFIG_PACKAGE_MAX_KB_DEFAULT = 512;

    /** config_venue_ops.CONFIG_PACKAGE_MAX_KB.overridable */
    public static final boolean CONFIG_PACKAGE_MAX_KB_OVERRIDABLE = false;

    /** config_venue_ops.CONFIG_REFRESH_INTERVAL_HOURS.default */
    public static final int CONFIG_REFRESH_INTERVAL_HOURS_DEFAULT = 6;

    /** config_venue_ops.CONFIG_REFRESH_INTERVAL_HOURS.jitter */
    public static final boolean CONFIG_REFRESH_INTERVAL_HOURS_JITTER = true;

    /** config_venue_ops.CONFIG_REFRESH_INTERVAL_HOURS.max */
    public static final int CONFIG_REFRESH_INTERVAL_HOURS_MAX = 24;

    /** config_venue_ops.CONFIG_REFRESH_INTERVAL_HOURS.min */
    public static final int CONFIG_REFRESH_INTERVAL_HOURS_MIN = 1;

    /** config_venue_ops.CONFIG_REFRESH_INTERVAL_HOURS.overridable */
    public static final boolean CONFIG_REFRESH_INTERVAL_HOURS_OVERRIDABLE = true;

    /** config_venue_ops.SPONSOR_ASSET_MAX_KB.cache_count */
    public static final int SPONSOR_ASSET_MAX_KB_CACHE_COUNT = 8;

    /** config_venue_ops.SPONSOR_ASSET_MAX_KB.cache_count_max */
    public static final int SPONSOR_ASSET_MAX_KB_CACHE_COUNT_MAX = 16;

    /** config_venue_ops.SPONSOR_ASSET_MAX_KB.cache_count_min */
    public static final int SPONSOR_ASSET_MAX_KB_CACHE_COUNT_MIN = 4;

    /** config_venue_ops.SPONSOR_ASSET_MAX_KB.default */
    public static final int SPONSOR_ASSET_MAX_KB_DEFAULT = 300;

    /** config_venue_ops.SPONSOR_ASSET_MAX_KB.max */
    public static final int SPONSOR_ASSET_MAX_KB_MAX = 512;

    /** config_venue_ops.SPONSOR_ASSET_MAX_KB.min */
    public static final int SPONSOR_ASSET_MAX_KB_MIN = 100;

    /** config_venue_ops.SPONSOR_ASSET_MAX_KB.overridable */
    public static final boolean SPONSOR_ASSET_MAX_KB_OVERRIDABLE = true;

    /** config_venue_ops.SUPPORT_RING_BUFFER_MB.default */
    public static final int SUPPORT_RING_BUFFER_MB_DEFAULT = 4;

    /** config_venue_ops.SUPPORT_RING_BUFFER_MB.max */
    public static final int SUPPORT_RING_BUFFER_MB_MAX = 16;

    /** config_venue_ops.SUPPORT_RING_BUFFER_MB.min */
    public static final int SUPPORT_RING_BUFFER_MB_MIN = 1;

    /** config_venue_ops.SUPPORT_RING_BUFFER_MB.overridable */
    public static final boolean SUPPORT_RING_BUFFER_MB_OVERRIDABLE = true;

    /** config_venue_ops.VENUE_ROOM_POST_RATE_PER_MIN.default */
    public static final int VENUE_ROOM_POST_RATE_PER_MIN_DEFAULT = 10;

    /** config_venue_ops.VENUE_ROOM_POST_RATE_PER_MIN.max */
    public static final int VENUE_ROOM_POST_RATE_PER_MIN_MAX = 30;

    /** config_venue_ops.VENUE_ROOM_POST_RATE_PER_MIN.min */
    public static final int VENUE_ROOM_POST_RATE_PER_MIN_MIN = 3;

    /** config_venue_ops.VENUE_ROOM_POST_RATE_PER_MIN.overridable */
    public static final boolean VENUE_ROOM_POST_RATE_PER_MIN_OVERRIDABLE = true;

    /** config_venue_ops.VOUCHER_NONCE_CACHE.count */
    public static final int VOUCHER_NONCE_CACHE_COUNT = 5000;

    /** config_venue_ops.VOUCHER_NONCE_CACHE.count_max */
    public static final int VOUCHER_NONCE_CACHE_COUNT_MAX = 20000;

    /** config_venue_ops.VOUCHER_NONCE_CACHE.count_min */
    public static final int VOUCHER_NONCE_CACHE_COUNT_MIN = 1000;

    /** config_venue_ops.VOUCHER_NONCE_CACHE.days */
    public static final int VOUCHER_NONCE_CACHE_DAYS = 90;

    /** config_venue_ops.VOUCHER_NONCE_CACHE.days_max */
    public static final int VOUCHER_NONCE_CACHE_DAYS_MAX = 365;

    /** config_venue_ops.VOUCHER_NONCE_CACHE.days_min */
    public static final int VOUCHER_NONCE_CACHE_DAYS_MIN = 30;

    /** config_venue_ops.VOUCHER_NONCE_CACHE.overridable */
    public static final boolean VOUCHER_NONCE_CACHE_OVERRIDABLE = true;

    // Resource budgets

    /** resource_budgets.ACTIVE_VENUE_BATTERY_MAX_PCT_30MIN.budget */
    public static final boolean ACTIVE_VENUE_BATTERY_MAX_PCT_30MIN_BUDGET = true;

    /** resource_budgets.ACTIVE_VENUE_BATTERY_MAX_PCT_30MIN.calibrated */
    public static final boolean ACTIVE_VENUE_BATTERY_MAX_PCT_30MIN_CALIBRATED = true;

    /** resource_budgets.ACTIVE_VENUE_BATTERY_MAX_PCT_30MIN.default */
    public static final int ACTIVE_VENUE_BATTERY_MAX_PCT_30MIN_DEFAULT = 6;

    /** resource_budgets.ACTIVE_VENUE_BATTERY_MAX_PCT_30MIN.overridable */
    public static final boolean ACTIVE_VENUE_BATTERY_MAX_PCT_30MIN_OVERRIDABLE = false;

    /** resource_budgets.ANDROID_DOWNLOAD_MAX_MB.budget */
    public static final boolean ANDROID_DOWNLOAD_MAX_MB_BUDGET = true;

    /** resource_budgets.ANDROID_DOWNLOAD_MAX_MB.default */
    public static final int ANDROID_DOWNLOAD_MAX_MB_DEFAULT = 40;

    /** resource_budgets.ANDROID_DOWNLOAD_MAX_MB.overridable */
    public static final boolean ANDROID_DOWNLOAD_MAX_MB_OVERRIDABLE = false;

    /** resource_budgets.COLD_LAUNCH_P95_MS.default */
    public static final int COLD_LAUNCH_P95_MS_DEFAULT = 2000;

    /** resource_budgets.COLD_LAUNCH_P95_MS.overridable */
    public static final boolean COLD_LAUNCH_P95_MS_OVERRIDABLE = false;

    /** resource_budgets.IDLE_BACKGROUND.battery_pct_max */
    public static final int IDLE_BACKGROUND_BATTERY_PCT_MAX = 0;

    /** resource_budgets.IDLE_BACKGROUND.overridable */
    public static final boolean IDLE_BACKGROUND_OVERRIDABLE = false;

    /** resource_budgets.IDLE_BACKGROUND.wake_locks_permitted */
    public static final boolean IDLE_BACKGROUND_WAKE_LOCKS_PERMITTED = false;

    /** resource_budgets.IOS_DOWNLOAD_MAX_MB.budget */
    public static final boolean IOS_DOWNLOAD_MAX_MB_BUDGET = true;

    /** resource_budgets.IOS_DOWNLOAD_MAX_MB.default */
    public static final int IOS_DOWNLOAD_MAX_MB_DEFAULT = 60;

    /** resource_budgets.IOS_DOWNLOAD_MAX_MB.overridable */
    public static final boolean IOS_DOWNLOAD_MAX_MB_OVERRIDABLE = false;

    /** resource_budgets.STEADY_STATE_RAM_MAX_MB.budget */
    public static final boolean STEADY_STATE_RAM_MAX_MB_BUDGET = true;

    /** resource_budgets.STEADY_STATE_RAM_MAX_MB.default */
    public static final int STEADY_STATE_RAM_MAX_MB_DEFAULT = 220;

    /** resource_budgets.STEADY_STATE_RAM_MAX_MB.overridable */
    public static final boolean STEADY_STATE_RAM_MAX_MB_OVERRIDABLE = false;

    // Onboarding safety

    /** onboarding_safety.ADULT_AGE_MINIMUM.overridable */
    public static final boolean ADULT_AGE_MINIMUM_OVERRIDABLE = false;

    /** onboarding_safety.ADULT_AGE_MINIMUM.years */
    public static final int ADULT_AGE_MINIMUM_YEARS = 18;

    /** onboarding_safety.VISIBLE_NEARBY_DURATION_SEC.default */
    public static final int VISIBLE_NEARBY_DURATION_SEC_DEFAULT = 3600;

    /** onboarding_safety.VISIBLE_NEARBY_DURATION_SEC.max */
    public static final int VISIBLE_NEARBY_DURATION_SEC_MAX = 28800;

    /** onboarding_safety.VISIBLE_NEARBY_DURATION_SEC.min */
    public static final int VISIBLE_NEARBY_DURATION_SEC_MIN = 900;

    /** onboarding_safety.VISIBLE_NEARBY_DURATION_SEC.overridable */
    public static final boolean VISIBLE_NEARBY_DURATION_SEC_OVERRIDABLE = true;
}
