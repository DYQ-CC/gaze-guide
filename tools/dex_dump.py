#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
dex_dump.py —— 从 dex 里提取类 / 方法 / 常量，用于逆向分析。

用法：
    python dex_dump.py <file.dex>             # 列出所有类
    python dex_dump.py <file.dex> --methods   # 列出方法
    python dex_dump.py <file.dex> --consts    # 尝试还原浮点常量
    python dex_dump.py <file.dex> --class Lcom/xxx/Bar;  # 看某个类

依赖：pip install androguard
说明：本脚本是本次逆向用到的工具的最小整理版。
"""
import sys
import struct
import logging

logging.disable(logging.CRITICAL)

try:
    from androguard.core.dex import DEX
except ImportError:
    print("需要 androguard: pip install androguard")
    sys.exit(1)


def decode_f32(i: int) -> float:
    return struct.unpack("<f", struct.pack("<i", i))[0]


def list_classes(d: DEX):
    for c in d.get_classes():
        print(c.get_name())


def list_methods(d: DEX):
    for c in d.get_classes():
        name = c.get_name()
        if "$" in name:
            continue
        print("===", name)
        flds = [f.get_name() for f in c.get_fields()]
        if flds:
            print("  fields:", ", ".join(flds))
        ms = [m.get_name() for m in c.get_methods()]
        print("  methods:", ", ".join(ms))


def dump_consts(d: DEX):
    """扫描所有 <init>/<clinit> 里的浮点常量与数组常量。"""
    for c in d.get_classes():
        if "$" in c.get_name():
            continue
        for m in c.get_methods():
            if m.get_name() not in ("<init>", "<clinit>"):
                continue
            code = m.get_code()
            if code is None:
                continue
            insns = list(code.get_bc().get_instructions())
            for ins in insns:
                nm = ins.get_name()
                out = ins.get_output()
                if nm.startswith("const") and "v" in out:
                    try:
                        v = int(out.rsplit(",", 1)[-1].strip(), 0)
                        if -1e9 < v < 1e9 and v not in (0, 1, -1):
                            f = decode_f32(v & 0xFFFFFFFF)
                            if -1e6 < f < 1e6 and abs(f) > 1e-6:
                                print(f"{c.get_name()}  {m.get_name()}  {nm} {v} -> {f:.6g}")
                    except Exception:
                        pass
                elif "fill-array-data-payload" in nm:
                    print(f"{c.get_name()}  {m.get_name()}  {out[:120]}")


def dump_class(d: DEX, target: str):
    c = d.get_class(target)
    if c is None:
        # 允许短名
        for x in d.get_classes():
            if target in x.get_name():
                c = x
                break
    if c is None:
        print("not found:", target)
        return
    print("===", c.get_name())
    for f in c.get_fields():
        print(f"  field {f.get_name()}: {f.get_descriptor()}")
    for m in c.get_methods():
        print(f"  method {m.get_name()}")
        code = m.get_code()
        if code is None:
            continue
        for ins in code.get_bc().get_instructions():
            print("      ", ins.get_name(), ins.get_output()[:160])


def main():
    if len(sys.argv) < 2:
        print(__doc__)
        sys.exit(0)
    path = sys.argv[1]
    d = DEX(open(path, "rb").read())
    args = sys.argv[2:]
    if "--methods" in args:
        list_methods(d)
    elif "--consts" in args:
        dump_consts(d)
    elif "--class" in args:
        idx = args.index("--class")
        dump_class(d, args[idx + 1] if idx + 1 < len(args) else "")
    else:
        list_classes(d)


if __name__ == "__main__":
    main()
