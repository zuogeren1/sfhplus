package mezz.jei.api.recipe;

import java.util.stream.Stream;

public interface IRecipeLookup<R> {
    IRecipeLookup<R> includeHidden();

    Stream<R> get();
}
