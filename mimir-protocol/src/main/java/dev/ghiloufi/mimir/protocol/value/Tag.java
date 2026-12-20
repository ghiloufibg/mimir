package dev.ghiloufi.mimir.protocol.value;

import dev.ghiloufi.mimir.core.MimirProtocolException;

public enum Tag {
  ARRAY('['),
  BYTE('B'),
  CHAR('C'),
  OBJECT('L'),
  FLOAT('F'),
  DOUBLE('D'),
  INT('I'),
  LONG('J'),
  SHORT('S'),
  VOID('V'),
  BOOLEAN('Z'),
  STRING('s'),
  THREAD('t'),
  THREAD_GROUP('g'),
  CLASS_LOADER('l'),
  CLASS_OBJECT('c');

  private final int code;

  Tag(final char code) {
    this.code = code;
  }

  public int code() {
    return code;
  }

  public boolean isObject() {
    return switch (this) {
      case ARRAY, OBJECT, STRING, THREAD, THREAD_GROUP, CLASS_LOADER, CLASS_OBJECT -> true;
      default -> false;
    };
  }

  public static Tag fromCode(final int code) {
    for (final Tag tag : values()) {
      if (tag.code == code) {
        return tag;
      }
    }
    throw new MimirProtocolException("unknown value tag " + code);
  }
}
