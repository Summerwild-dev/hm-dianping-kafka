package com.hmdp.utils;

public interface ILock {

    boolean trylock(long timeoutsec);

    void unlock();
}
