package mezz.jei.api.recipe;

import mezz.jei.api.recipe.types.IRecipeType;

public interface IRecipeManager {
    <R> IRecipeLookup<R> createRecipeLookup(IRecipeType<R> recipeType);
}
