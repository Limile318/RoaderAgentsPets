package com.roaderagent.core.alert;

/**
 * Alert priority. HIGH is reserved for requests that need the user in the source agent.
 */
public enum AlertPriority
{
    HIGH(0),
    NORMAL(1),
    LOW(2),
    NONE(3);

    private final int sortOrder;

    AlertPriority(int sortOrder)
    {
        this.sortOrder = sortOrder;
    }

    /**
     * Returns a sort order where lower values are more urgent.
     *
     * @return numeric order
     */
    public int sortOrder()
    {
        return sortOrder;
    }
}
