/* Minimal legacy C++ ABI compatibility for the API 3 ARMv5 build.
 * These intentionally match the existing shim's no-op finalizer and
 * successful no-op atexit registration; they are not a full libc++ ABI. */
int __cxa_atexit(void (*destructor)(void *), void *object, void *dso)
{
    (void)destructor;
    (void)object;
    (void)dso;
    return 0;
}

void __cxa_finalize(void *dso)
{
    (void)dso;
}
